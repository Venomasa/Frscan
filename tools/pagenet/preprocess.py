"""Shrink DocCornerDataset parquet shards into compact JPEG lists (long side 384) + corners."""
import os, sys, glob
import numpy as np
import pyarrow.parquet as pq
import cv2

SRC = sys.argv[1]      # folder holding train/ and val/ parquet shards
DST = sys.argv[2]      # output folder (PREP for train.py)
LONG = 384
os.makedirs(DST, exist_ok=True)

for split in ("train", "val"):
    out = []
    for path in sorted(glob.glob(os.path.join(SRC, split, "*.parquet"))):
        try:
            table = pq.read_table(path)
        except Exception as e:
            print("skip", path, e, flush=True)
            continue
        cols = table.column_names
        d = table.to_pydict()
        for i in range(table.num_rows):
            img = d["image"][i]
            raw = img["bytes"] if isinstance(img, dict) else img
            arr = cv2.imdecode(np.frombuffer(raw, np.uint8), cv2.IMREAD_COLOR)
            if arr is None:
                continue
            h, w = arr.shape[:2]
            s = LONG / max(h, w)
            if s < 1:
                arr = cv2.resize(arr, (max(1, round(w * s)), max(1, round(h * s))), interpolation=cv2.INTER_AREA)
            ok, enc = cv2.imencode(".jpg", arr, [cv2.IMWRITE_JPEG_QUALITY, 92])
            neg = bool(d["is_negative"][i])
            keys = ["corner_tl_x", "corner_tl_y", "corner_tr_x", "corner_tr_y",
                    "corner_br_x", "corner_br_y", "corner_bl_x", "corner_bl_y"]
            vals = [d[k][i] for k in keys]
            if neg or any(v is None for v in vals):
                corners = None
            else:
                corners = np.array(vals, np.float32).reshape(4, 2)
            out.append((enc.tobytes(), corners, d["filename"][i]))
        print(split, path, len(out), flush=True)
        del table, d
    offs = np.zeros((len(out), 2), np.int64)
    corners = np.full((len(out), 4, 2), np.nan, np.float32)
    with open(os.path.join(DST, split + ".bin"), "wb") as f:
        pos = 0
        for k, (b, c, _) in enumerate(out):
            f.write(b)
            offs[k] = (pos, len(b))
            pos += len(b)
            if c is not None:
                corners[k] = c
    np.save(os.path.join(DST, split + "_idx.npy"), offs)
    np.save(os.path.join(DST, split + "_corners.npy"), corners)
    with open(os.path.join(DST, split + "_names.txt"), "w", encoding="utf-8") as f:
        f.write("\n".join(str(n) for _, _, n in out))
    print("done", split, len(out), flush=True)
