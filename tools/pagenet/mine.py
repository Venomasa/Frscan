"""Score the current model on every labelled training photo (mask IoU at the output size).

Writes {PREP}/{split}_iou.npy (NaN for photos without a document) so train.py can show the
photos the model still gets wrong more often (HARD=1)."""
import os
import numpy as np
import cv2
import torch
from model import PageNet, SIZE
from train import poly_mask

PREP = os.environ.get("PREP", "prep")
MODEL = os.environ.get("MODEL", "runsB/last.pt")


def main():
    dev = "cuda"
    net = PageNet().to(dev).eval()
    net.load_state_dict(torch.load(MODEL, map_location=dev))
    for sp in os.environ.get("SPLITS", "train,val").split(","):
        idx = np.load(f"{PREP}/{sp}_idx.npy")
        corners = np.load(f"{PREP}/{sp}_corners.npy")
        blob = np.memmap(f"{PREP}/{sp}.bin", np.uint8, "r")
        iou = np.full(len(idx), np.nan, np.float32)
        todo = [i for i in range(len(idx)) if not np.isnan(corners[i, 0, 0])]
        for b in range(0, len(todo), 128):
            batch = todo[b:b + 128]
            xs = []
            for i in batch:
                o, n = idx[i]
                img = cv2.imdecode(np.asarray(blob[o:o + n]), cv2.IMREAD_COLOR)
                rgb = cv2.cvtColor(cv2.resize(img, (SIZE, SIZE), interpolation=cv2.INTER_AREA), cv2.COLOR_BGR2RGB)
                xs.append((rgb.astype(np.float32) - 127.5) / 127.5)
            x = torch.from_numpy(np.stack(xs)).permute(0, 3, 1, 2).contiguous().to(dev)
            with torch.no_grad():
                p = torch.sigmoid(net(x))[:, 0].cpu().numpy()
            half = p.shape[1]
            for k, i in enumerate(batch):
                g = poly_mask(corners[i] * half, half, half) > 0.5
                m = p[k] > 0.5
                iou[i] = (g & m).sum() / max(1, (g | m).sum())
        np.save(f"{PREP}/{sp}_iou.npy", iou)
        v = iou[~np.isnan(iou)]
        print(sp, "photos", len(v), "mean IoU %.3f" % v.mean(), "below 0.9: %.1f%%" % (100 * (v < 0.9).mean()),
              "below 0.5: %.1f%%" % (100 * (v < 0.5).mean()), flush=True)


if __name__ == "__main__":
    main()
