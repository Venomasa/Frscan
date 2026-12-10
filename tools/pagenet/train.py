"""Train PageNet on DocCornerDataset (+ synthetic page composites). Validates on the private real samples."""
import os, sys, glob, math, random, time
import numpy as np
import cv2
import torch
import torch.nn as nn
import torch.nn.functional as F
from torch.utils.data import Dataset, DataLoader, WeightedRandomSampler
from model import PageNet, SIZE

PREP = os.environ.get("PREP", "prep")
PAGES = os.environ.get("PAGES", "pages")
SAMPLES = os.environ.get("SAMPLES", "../../app/samples-local")
OUT = os.environ.get("OUT", "runs")
cv2.setNumThreads(0)

# Ground-truth sheets of the private samples (normalized, clockwise from top-left)
GT = {
    "g00_h0": [(0.032, 0.020), (0.934, 0.012), (1.0, 0.975), (0.052, 0.990)],
    "g01_v90": [(0.007, 0.066), (1.0, 0.0), (0.980, 0.975), (0.030, 0.971)],
    "g02_v90": [(0.0, 0.046), (1.0, 0.012), (0.993, 0.978), (0.010, 1.0)],
    "g03_v90": [(0.010, 0.019), (1.0, 0.0), (0.948, 1.0), (0.0, 0.931)],
    "g04_v90": [(0.020, 0.056), (0.965, 0.032), (0.918, 1.0), (0.0, 0.971)],
    "s01_h0": [(0.165, 0.137), (0.865, 0.160), (0.835, 0.905), (0.150, 0.890)],
    "s02_h0": [(0.096, 0.211), (0.875, 0.235), (0.890, 1.0), (0.097, 1.0)],
    "s03_x": [(0.440, 0.265), (0.960, 0.680), (0.470, 1.190), (-0.020, 0.470)],
    "s04_x": [(0.605, 0.202), (0.965, 0.450), (0.473, 1.191), (-0.092, 0.569)],
    "s05_h0": [(0.270, 0.230), (0.765, 0.235), (0.735, 0.760), (0.250, 0.755)],
    "s07_v270": [(0.0, 0.065), (0.955, 0.055), (0.970, 0.955), (0.0, 0.965)],
    "s08_v270": [(0.0, 0.200), (0.995, 0.190), (0.990, 0.750), (0.0, 0.745)],
    "s09_v": [(0.235, 0.085), (0.860, 0.105), (0.800, 0.830), (0.240, 0.740)],
    "s10_h180": [(0.085, 0.115), (0.850, 0.130), (0.830, 0.950), (0.100, 0.960)],
    "s11_v270": [(0.0, 0.183), (0.713, 0.148), (0.775, 0.850), (0.0, 0.893)],
}


def read_rgb(path):
    with open(path, "rb") as f:
        w = int.from_bytes(f.read(4), "big")
        h = int.from_bytes(f.read(4), "big")
        a = np.frombuffer(f.read(w * h * 3), np.uint8).reshape(h, w, 3)
    return a  # RGB


def to_input(rgb):
    x = cv2.resize(rgb, (SIZE, SIZE), interpolation=cv2.INTER_AREA).astype(np.float32)
    return torch.from_numpy((x - 127.5) / 127.5).permute(2, 0, 1)


def poly_mask(pts, w, h, sub=4):
    """Anti-aliased polygon fill (pts in pixels)."""
    m = np.zeros((h * sub, w * sub), np.uint8)
    p = np.round(np.asarray(pts, np.float64) * sub * 16).astype(np.int32)
    cv2.fillPoly(m, [p], 255, lineType=cv2.LINE_8, shift=4)
    return cv2.resize(m, (w, h), interpolation=cv2.INTER_AREA).astype(np.float32) / 255.0


# ---------------------------------------------------------------- augmentation

def photometric(img):
    img = img.astype(np.float32)
    # white balance / color temperature
    img *= np.random.uniform(0.75, 1.2, 3)[None, None, :]
    # brightness / contrast / gamma
    img = (img - 128) * np.random.uniform(0.6, 1.3) + 128 + np.random.uniform(-40, 30)
    img = np.clip(img, 0, 255)
    img = 255 * (img / 255) ** np.random.uniform(0.7, 1.5)
    h, w = img.shape[:2]
    # lighting gradient / shadow
    if random.random() < 0.6:
        yy, xx = np.mgrid[0:h, 0:w].astype(np.float32)
        a = random.uniform(0, 2 * math.pi)
        g = (np.cos(a) * xx / w + np.sin(a) * yy / h)
        g = (g - g.min()) / (g.max() - g.min() + 1e-6)
        img *= (1 - random.uniform(0.1, 0.55) * g)[..., None]
    if random.random() < 0.3:  # hard shadow blob (hand / phone)
        cx, cy = random.uniform(0, w), random.uniform(0, h)
        ax, ay = random.uniform(0.1, 0.5) * w, random.uniform(0.1, 0.5) * h
        m = np.zeros((h, w), np.float32)
        cv2.ellipse(m, (int(cx), int(cy)), (int(ax), int(ay)), random.uniform(0, 180), 0, 360, 1.0, -1)
        m = cv2.GaussianBlur(m, (0, 0), random.uniform(3, 15))
        img *= (1 - random.uniform(0.2, 0.5) * m)[..., None]
    if random.random() < 0.1:
        g = img.mean(2, keepdims=True)
        img = np.repeat(g, 3, 2)
    if random.random() < 0.3:
        img = cv2.GaussianBlur(img, (0, 0), random.uniform(0.3, 1.5))
    if random.random() < 0.4:
        img += np.random.normal(0, random.uniform(2, 10), img.shape).astype(np.float32)
    img = np.clip(img, 0, 255).astype(np.uint8)
    if random.random() < 0.5:
        ok, enc = cv2.imencode(".jpg", img, [cv2.IMWRITE_JPEG_QUALITY, random.randint(35, 95)])
        img = cv2.imdecode(enc, cv2.IMREAD_COLOR)
    return img


def geometric(img, pts):
    """Random 90-degree turn, flip, zoom/crop with perspective; returns SIZE x SIZE image and pts."""
    h, w = img.shape[:2]
    k = random.randint(0, 3)
    for _ in range(k):
        img = cv2.rotate(img, cv2.ROTATE_90_CLOCKWISE)
        if pts is not None:
            pts = np.stack([img.shape[1] - 1 - pts[:, 1], pts[:, 0]], 1)
    if random.random() < 0.5:
        img = img[:, ::-1]
        if pts is not None:
            pts = np.stack([img.shape[1] - 1 - pts[:, 0], pts[:, 1]], 1)
    h, w = img.shape[:2]
    # crop window in source pixels
    r = random.random()
    if r < 0.45:
        s = random.uniform(0.55, 1.0)
    elif r < 0.9:
        s = 1.0
    else:
        s = random.uniform(1.0, 1.15)
    cw, ch = w * s * random.uniform(0.9, 1.1), h * s * random.uniform(0.9, 1.1)
    cx = random.uniform(min(cw / 2, w - cw / 2), max(cw / 2, w - cw / 2))
    cy = random.uniform(min(ch / 2, h - ch / 2), max(ch / 2, h - ch / 2))
    ang = math.radians(random.gauss(0, 6) if random.random() < 0.7 else 0)
    ca, sa = math.cos(ang), math.sin(ang)
    src = []
    for dx, dy in ((-1, -1), (1, -1), (1, 1), (-1, 1)):
        x, y = dx * cw / 2, dy * ch / 2
        x, y = x * ca - y * sa, x * sa + y * ca
        j = 0.06 if random.random() < 0.5 else 0.0
        src.append((cx + x + random.uniform(-j, j) * cw, cy + y + random.uniform(-j, j) * ch))
    dst = [(0, 0), (SIZE, 0), (SIZE, SIZE), (0, SIZE)]
    H = cv2.getPerspectiveTransform(np.float32(src), np.float32(dst))
    border = random.choice([cv2.BORDER_REFLECT_101, cv2.BORDER_REPLICATE, cv2.BORDER_CONSTANT])
    val = tuple(int(v) for v in np.random.randint(0, 255, 3))
    out = cv2.warpPerspective(np.ascontiguousarray(img), H, (SIZE, SIZE), flags=cv2.INTER_AREA if s > 1.5 else cv2.INTER_LINEAR,
                              borderMode=border, borderValue=val)
    if pts is not None:
        p = cv2.perspectiveTransform(pts.reshape(-1, 1, 2).astype(np.float32), H).reshape(-1, 2)
        return out, p
    return out, None


class DocData(Dataset):
    def __init__(self, splits, synth=0.35, epoch_len=None):
        self.items = []  # (split, index)
        self.corners = {}
        self.idx = {}
        self.names = {}
        for sp in splits:
            self.idx[sp] = np.load(f"{PREP}/{sp}_idx.npy")
            self.corners[sp] = np.load(f"{PREP}/{sp}_corners.npy")
            names = open(f"{PREP}/{sp}_names.txt", encoding="utf-8").read().split("\n")
            self.names[sp] = names
            skip = tuple(p for p in os.environ.get("EXCLUDE", "").split(",") if p)
            self.items += [(sp, i) for i in range(len(self.idx[sp])) if not (skip and names[i].startswith(skip))]
        self.neg = [k for k, (sp, i) in enumerate(self.items) if np.isnan(self.corners[sp][i, 0, 0])]
        self.pos = [k for k, (sp, i) in enumerate(self.items) if not np.isnan(self.corners[sp][i, 0, 0])]
        # HARD=1: draw labelled photos the current model still gets wrong (mine.py) up to 5x as often.
        # HARD_SKIP lists name prefixes never boosted (e.g. hand-held ID card selfies, which are
        # not scanner photos and would pull the model towards small objects inside pages).
        self.pos_cum = None
        if os.environ.get("HARD") and self.pos:
            iou = {sp: np.load(f"{PREP}/{sp}_iou.npy") for sp in splits}
            skip_hard = set(p for p in os.environ.get("HARD_SKIP", "").split(",") if p)
            w = []
            for k in self.pos:
                sp, i = self.items[k]
                v = iou[sp][i]
                prefix = self.names[sp][i].replace("-", "_").split("_")[0]
                if np.isnan(v) or prefix in skip_hard:
                    w.append(1.0)
                else:
                    w.append(1.0 + 4.0 * min(1.0, max(0.0, 0.95 - float(v)) / 0.45))
            self.pos_cum = np.cumsum(w)
            print("hard weighting: mean weight %.2f" % float(np.mean(w)), flush=True)
        self.pages = [open(f, "rb").read() for f in sorted(glob.glob(PAGES + "/*.jpg"))]
        self.synth = synth
        self.bins = {}
        self.epoch_len = epoch_len or len(self.items)

    def raw(self, k):
        sp, i = self.items[k]
        if sp not in self.bins:
            self.bins[sp] = np.memmap(f"{PREP}/{sp}.bin", np.uint8, "r")
        o, n = self.idx[sp][i]
        img = cv2.imdecode(np.asarray(self.bins[sp][o:o + n]), cv2.IMREAD_COLOR)
        c = self.corners[sp][i]
        if np.isnan(c[0, 0]):
            return img, None
        h, w = img.shape[:2]
        return img, c * np.float32([w, h])

    def rectified(self):
        """A paper texture: rendered page or a real document unwarped from a labelled photo."""
        if random.random() < 0.6 or not self.pos:
            p = cv2.imdecode(np.frombuffer(random.choice(self.pages), np.uint8), cv2.IMREAD_COLOR)
            return p
        img, c = self.raw(random.choice(self.pos))
        W, Hh = 300, 420
        if np.linalg.norm(c[1] - c[0]) > np.linalg.norm(c[3] - c[0]):
            W, Hh = 420, 300
        M = cv2.getPerspectiveTransform(c.astype(np.float32), np.float32([(0, 0), (W, 0), (W, Hh), (0, Hh)]))
        return cv2.warpPerspective(img, M, (W, Hh))

    def composite(self):
        bg, _ = self.raw(random.choice(self.neg))
        if random.random() < 0.3:  # plain desk / table
            col = np.random.randint(20, 230, 3)
            bg = np.full((288, 384, 3), col, np.uint8)
            bg = cv2.add(bg, np.random.randint(0, 25, bg.shape, dtype=np.uint8))
            bg = cv2.GaussianBlur(bg, (0, 0), random.uniform(0.5, 3))
        H, W = bg.shape[:2]
        canvas = bg.copy()

        def place(page, scale, center, ang, persp):
            ph, pw = page.shape[:2]
            s = scale * min(W, H) / max(ph, pw)
            hw, hh = pw * s / 2, ph * s / 2
            ca, sa = math.cos(ang), math.sin(ang)
            q = []
            for dx, dy in ((-1, -1), (1, -1), (1, 1), (-1, 1)):
                x, y = dx * hw * (1 + random.uniform(-persp, persp)), dy * hh * (1 + random.uniform(-persp, persp))
                q.append((center[0] + x * ca - y * sa, center[1] + x * sa + y * ca))
            q = np.float32(q)
            M = cv2.getPerspectiveTransform(np.float32([(0, 0), (pw, 0), (pw, ph), (0, ph)]), q)
            warped = cv2.warpPerspective(page, M, (W, H))
            m = cv2.warpPerspective(np.full((ph, pw), 255, np.uint8), M, (W, H))
            return warped, m, q

        scale = random.uniform(0.6, 1.5)
        center = (W / 2 + random.uniform(-0.25, 0.25) * W, H / 2 + random.uniform(-0.25, 0.25) * H)
        ang = random.uniform(-0.6, 0.6) if random.random() < 0.7 else random.uniform(-math.pi, math.pi)
        # sheets lying under / beside the main one (stacks, neighbours)
        for _ in range(random.choice([0, 0, 1, 1, 2, 3])):
            other = self.rectified()
            off = (random.uniform(-0.5, 0.5) * W, random.uniform(-0.5, 0.5) * H)
            w2, m2, _ = place(other, scale * random.uniform(0.8, 1.2), (center[0] + off[0], center[1] + off[1]),
                              ang + random.uniform(-0.3, 0.3), 0.05)
            canvas[m2 > 127] = w2[m2 > 127]
        page = self.rectified()
        wp, mp, q = place(page, scale, center, ang, 0.08)
        # soft drop shadow
        sh = cv2.GaussianBlur(mp, (0, 0), random.uniform(2, 8)).astype(np.float32) / 255
        canvas = (canvas * (1 - 0.35 * random.random() * sh[..., None])).astype(np.uint8)
        a = (mp.astype(np.float32) / 255)[..., None]
        canvas = (canvas * (1 - a) + wp * a).astype(np.uint8)
        # occluders on top (hand, pen, calculator) partly over the page
        for _ in range(random.choice([0, 0, 1, 2])):
            col = tuple(int(v) for v in np.random.randint(0, 255, 3))
            cx, cy = random.uniform(0, W), random.uniform(0, H)
            if random.random() < 0.5:
                cv2.ellipse(canvas, (int(cx), int(cy)), (int(random.uniform(10, 60)), int(random.uniform(10, 40))),
                            random.uniform(0, 180), 0, 360, col, -1)
            else:
                cv2.line(canvas, (int(cx), int(cy)), (int(cx + random.uniform(-120, 120)), int(cy + random.uniform(-120, 120))),
                         col, random.randint(3, 10))
        return canvas, q

    def pick_pos(self):
        if self.pos_cum is None:
            return random.choice(self.pos)
        j = int(np.searchsorted(self.pos_cum, random.random() * self.pos_cum[-1], side="right"))
        return self.pos[min(j, len(self.pos) - 1)]

    def __len__(self):
        return self.epoch_len

    def __getitem__(self, _):
        r = random.random()
        if r < self.synth:
            img, pts = self.composite()
        elif r < self.synth + 0.08:
            img, pts = self.raw(random.choice(self.neg))
        else:
            img, pts = self.raw(self.pick_pos())
        img, pts = geometric(img, pts)
        img = photometric(img)
        half = SIZE // 2
        if pts is None:
            mask = np.zeros((half, half), np.float32)
        else:
            mask = poly_mask(pts / 2, half, half)
        rgb = np.ascontiguousarray(cv2.cvtColor(img, cv2.COLOR_BGR2RGB))
        return torch.from_numpy(rgb), torch.from_numpy((mask * 255).astype(np.uint8))[None]


def loss_fn(logits, t):
    bce = F.binary_cross_entropy_with_logits(logits, t, reduction="none")
    band = (F.max_pool2d(t, 5, 1, 2) - (-F.max_pool2d(-t, 5, 1, 2))) > 0.3
    w = 1 + 4 * band.float()
    bce = (bce * w).sum() / w.sum()
    p = torch.sigmoid(logits)
    inter = (p * t).sum((1, 2, 3))
    union = p.sum((1, 2, 3)) + t.sum((1, 2, 3))
    has = (t.sum((1, 2, 3)) > 0).float()
    dice = 1 - (2 * inter + 1) / (union + 1)
    dice = (dice * has).sum() / has.sum().clamp(min=1)
    return bce + 0.5 * dice


def eval_samples(model, dev, dump=None):
    model.eval()
    res = {}
    with torch.no_grad():
        for name, gt in GT.items():
            path = f"{SAMPLES}/{name}.rgb"
            if not os.path.exists(path):
                continue
            rgb = read_rgb(path)
            x = to_input(rgb)[None].to(dev)
            p = torch.sigmoid(model(x))[0, 0].cpu().numpy()
            n = p.shape[0]
            g = poly_mask(np.float32(gt) * n, n, n) > 0.5
            m = p > 0.5
            iou = (g & m).sum() / max(1, (g | m).sum())
            res[name] = iou
            if dump:
                os.makedirs(dump, exist_ok=True)
                cv2.imwrite(f"{dump}/{name}.png", (p * 255).astype(np.uint8))
    model.train()
    return res


def main():
    torch.backends.cudnn.benchmark = True
    dev = "cuda"
    epochs = int(os.environ.get("EPOCHS", 30))
    splits = os.environ.get("SPLITS", "train,val").split(",")
    data = DocData(splits, epoch_len=int(os.environ.get("EPOCH_LEN", 20000)))
    print("items", len(data.items), "pos", len(data.pos), "neg", len(data.neg), flush=True)
    dl = DataLoader(data, batch_size=48, num_workers=int(os.environ.get("WORKERS", 3)), persistent_workers=True,
                    drop_last=True, pin_memory=False, prefetch_factor=4)
    model = PageNet().to(dev)
    if os.environ.get("RESUME"):
        model.load_state_dict(torch.load(os.environ["RESUME"]))
    lr = float(os.environ.get("LR", 3e-3))
    opt = torch.optim.AdamW(model.parameters(), lr=lr, weight_decay=1e-4)
    steps = epochs * len(dl)
    sched = torch.optim.lr_scheduler.OneCycleLR(opt, max_lr=lr, total_steps=steps, pct_start=0.05)
    os.makedirs(OUT, exist_ok=True)
    best = 0
    for ep in range(epochs):
        t0 = time.time()
        tot = 0
        for i, (x, t) in enumerate(dl):
            x = (x.to(dev).permute(0, 3, 1, 2).contiguous().float() - 127.5) / 127.5
            t = t.to(dev).float() / 255.0
            logits = model(x)
            loss = loss_fn(logits, t)
            opt.zero_grad(set_to_none=True)
            loss.backward()
            opt.step()
            sched.step()
            tot += loss.item()
        res = eval_samples(model, dev)
        mean = float(np.mean(list(res.values()))) if res else 0.0
        print(f"ep {ep} loss {tot / len(dl):.4f} samples {mean:.3f} min {min(res.values(), default=0):.3f} "
              f"{time.time() - t0:.0f}s " + " ".join(f"{k[:3]}={v:.2f}" for k, v in res.items()), flush=True)
        torch.save(model.state_dict(), f"{OUT}/last.pt")
        if mean >= best:
            best = mean
            torch.save(model.state_dict(), f"{OUT}/best.pt")


if __name__ == "__main__":
    main()
