# pagenet: the auto-crop sheet detector

These scripts train the small network behind `app/src/main/assets/pagenet.bin`, which
`PageSegmenter` runs in pure Kotlin to mark the sheet of paper in a photo. `AutoDocumentDetector`
then fits the crop to straight edges of that mask and snaps each side onto the paper edge in the photo.

None of this is part of the app build. It needs Python 3 with PyTorch, OpenCV, NumPy and PyArrow.

## Data

- [DocCornerDataset](https://huggingface.co/datasets/mapo80/DocCornerDataset) parquet shards
  (`train/` and `val/`). The shipped model leaves out the research-only subsets
  (`EXCLUDE=midv500,midv2019,smartdoc`), so it uses only the COCO and Roboflow Universe parts
  (CC BY 4.0).
- Synthetic pages from `render_pages.py` (forms, tables, Arabic and English text) composited onto
  the dataset's photos that contain no document, with neighbouring sheets, shadows and occluders.

## Steps

```bash
python preprocess.py path/to/DocCornerDataset prep      # images shrunk to 384 px + corners
python render_pages.py pages 500                        # synthetic page textures
PREP=prep PAGES=pages OUT=runs EXCLUDE=midv500,midv2019,smartdoc \
  EPOCHS=40 EPOCH_LEN=24000 WORKERS=4 python train.py
python export.py runs/last.pt ../../app/src/main/assets/pagenet.bin \
  ../../app/src/test/resources/pagenet_ref.bin
```

The shipped model (since 1.8.3) adds a second, fine-tuning round that shows the labelled photos the
first model still gets wrong more often. `mine.py` scores every training photo; ID cards held up
to the camera are left at normal weight (`HARD_SKIP`), since they are not scanner photos:

```bash
PREP=prep MODEL=runs/last.pt python mine.py             # writes prep/{split}_iou.npy
PREP=prep PAGES=pages OUT=runs2 EXCLUDE=midv500,midv2019,smartdoc \
  HARD=1 HARD_SKIP=id,card,idcard,ktp,cs,is RESUME=runs/last.pt LR=1e-3 \
  EPOCHS=20 EPOCH_LEN=24000 WORKERS=4 python train.py
```

`export.py` folds BatchNorm into the convolutions, stores int8 weights with a float scale per
output channel, and writes the reference output that `PageSegmenterTest` checks the Kotlin
runtime against. If you change `model.py`, change the layer graph in `PageSegmenter.kt` the same way.
