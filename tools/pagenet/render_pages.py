"""Render varied fake document pages (forms, tables, text, invoices) as JPEGs for synthetic composites."""
import os, random, sys
from PIL import Image, ImageDraw, ImageFont

OUT = sys.argv[1]
N = int(sys.argv[2]) if len(sys.argv) > 2 else 400
os.makedirs(OUT, exist_ok=True)
F = "C:/Windows/Fonts/"
LATIN = ["arial.ttf", "arialbd.ttf", "times.ttf", "timesbd.ttf", "calibri.ttf", "calibrib.ttf",
         "consola.ttf", "cour.ttf", "georgia.ttf", "tahoma.ttf", "verdana.ttf"]
ARABIC = ["arabtype.ttf", "majalla.ttf", "andlso.ttf", "tahoma.ttf", "arial.ttf", "times.ttf"]
LATIN = [f for f in LATIN if os.path.exists(F + f)]
ARABIC = [f for f in ARABIC if os.path.exists(F + f)]
AR_WORDS = "الشركة العربية للتجارة فاتورة رقم التاريخ العميل الكمية السعر الإجمالي المبلغ الضريبة شكرا لتعاملكم معنا عنوان القاهرة مصر هاتف ملاحظات توقيع المستلم البيان الصنف الوحدة الخصم صافي".split()
EN_WORDS = "invoice date total amount customer quantity price description account number tax payment due company address phone note signature received order item unit discount balance report summary the of and to in for with on by this that".split()


def font(names, size):
    return ImageFont.truetype(F + random.choice(names), size)


def text_line(d, x, y, w, size, arabic, color):
    words = AR_WORDS if arabic else EN_WORDS
    f = font(ARABIC if arabic else LATIN, size)
    s = " ".join(random.choice(words) for _ in range(random.randint(2, 14)))
    if random.random() < 0.3:
        s += " " + str(random.randint(1, 999999))
    tw = d.textlength(s, font=f)
    while tw > w and len(s) > 4:
        s = s[: int(len(s) * 0.8)]
        tw = d.textlength(s, font=f)
    xx = x + w - tw if arabic else x
    d.text((xx, y), s, fill=color, font=f)


def page(i):
    W = random.choice([620, 700, 760])
    H = int(W * random.choice([1.414, 1.414, 1.294, 1.5, 0.707]))
    tone = random.randint(225, 255)
    tint = [max(0, min(255, tone + random.randint(-12, 6))) for _ in range(3)]
    if random.random() < 0.12:  # colored paper
        tint = [random.randint(150, 255) for _ in range(3)]
    img = Image.new("RGB", (W, H), tuple(tint))
    d = ImageDraw.Draw(img)
    ink = tuple(random.randint(0, 60) for _ in range(3))
    if random.random() < 0.25:
        ink = (random.randint(0, 40), random.randint(0, 60), random.randint(80, 160))
    m = random.randint(int(W * 0.04), int(W * 0.1))
    arabic = random.random() < 0.6
    y = m
    # header band / logo
    if random.random() < 0.5:
        bh = random.randint(30, 90)
        col = tuple(random.randint(0, 200) for _ in range(3))
        if random.random() < 0.5:
            d.rectangle([m, y, W - m, y + bh], fill=col)
        else:
            d.ellipse([m, y, m + bh, y + bh], outline=col, width=4)
        y += bh + 10
    full_bleed = random.random() < 0.15  # dark band touching the page edge
    if full_bleed:
        d.rectangle([0, H - random.randint(20, 80), W, H], fill=tuple(random.randint(0, 120) for _ in range(3)))
    while y < H - m - 20:
        kind = random.random()
        if kind < 0.45:
            size = random.randint(12, 26)
            for _ in range(random.randint(1, 8)):
                if y > H - m - size:
                    break
                text_line(d, m, y, W - 2 * m, size, arabic, ink)
                y += int(size * random.uniform(1.3, 1.9))
        elif kind < 0.75:
            rows = random.randint(3, 14)
            cols = random.randint(2, 6)
            rh = random.randint(18, 34)
            th = rows * rh
            if y + th > H - m:
                rows = max(1, (H - m - y) // rh)
                th = rows * rh
            xs = sorted(random.sample(range(m + 20, W - m - 20), cols - 1))
            lw = random.choice([1, 1, 2])
            d.rectangle([m, y, W - m, y + th], outline=ink, width=lw)
            for xx in xs:
                d.line([xx, y, xx, y + th], fill=ink, width=lw)
            for r in range(1, rows):
                d.line([m, y + r * rh, W - m, y + r * rh], fill=ink, width=lw)
            if random.random() < 0.5:
                d.rectangle([m, y, W - m, y + rh], fill=tuple(random.randint(150, 230) for _ in range(3)))
            for r in range(rows):
                edges = [m] + xs + [W - m]
                for c in range(cols):
                    if random.random() < 0.7:
                        text_line(d, edges[c] + 4, y + r * rh + 3, edges[c + 1] - edges[c] - 8,
                                  max(10, rh - 10), arabic, ink)
            y += th + random.randint(10, 30)
        elif kind < 0.85:
            # handwriting-ish scribbles / signature
            px, py = random.randint(m, W - m), y + 10
            for _ in range(random.randint(10, 40)):
                nx, ny = px + random.randint(-30, 30), py + random.randint(-8, 8)
                d.line([px, py, nx, ny], fill=(random.randint(0, 50), random.randint(0, 50), random.randint(60, 200)), width=2)
                px, py = max(m, min(W - m, nx)), ny
            y += 40
        else:
            y += random.randint(10, 60)
            d.line([m, y, W - m, y], fill=ink, width=random.choice([1, 2, 3]))
            y += 10
    if random.random() < 0.3:  # border frame printed on the page
        o = random.randint(6, 30)
        d.rectangle([o, o, W - o, H - o], outline=ink, width=random.choice([1, 2, 4]))
    img.save(os.path.join(OUT, f"p{i:04d}.jpg"), quality=90)


if __name__ == "__main__":
    random.seed(7)
    for i in range(N):
        page(i)
