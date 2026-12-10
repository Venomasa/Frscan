"""Fold BN, quantize to int8 per output channel, write pagenet.bin + a parity vector for the JVM test.
Also reports how much int8 changes the sample IoUs."""
import struct, sys, os
import numpy as np
import torch
import torch.nn as nn
from model import PageNet, SIZE
from train import eval_samples, read_rgb, to_input, SAMPLES

ckpt, out_bin, out_ref = sys.argv[1], sys.argv[2], sys.argv[3]
model = PageNet()
model.load_state_dict(torch.load(ckpt, map_location="cpu"))
model.eval()

convs = []
mods = list(model.modules())
for i, m in enumerate(mods):
    if isinstance(m, nn.Conv2d):
        w = m.weight.detach().double()
        b = m.bias.detach().double() if m.bias is not None else torch.zeros(w.shape[0], dtype=torch.float64)
        nxt = mods[i + 1] if i + 1 < len(mods) else None
        if isinstance(nxt, nn.BatchNorm2d):
            g = nxt.weight.detach().double() / torch.sqrt(nxt.running_var.double() + nxt.eps)
            w = w * g[:, None, None, None]
            b = (b - nxt.running_mean.double()) * g + nxt.bias.detach().double()
        convs.append((m, w, b))

blob = [struct.pack(">ii", 0x50474E31, len(convs))]
deq = []
for m, w, b in convs:
    cout, cin, k, _ = w.shape
    flat = w.reshape(cout, -1)
    scale = flat.abs().max(1).values.clamp(min=1e-12) / 127.0
    q = torch.round(flat / scale[:, None]).clamp(-127, 127).to(torch.int8)
    deq.append((m, (q.double() * scale[:, None]).reshape(w.shape), b))
    blob.append(struct.pack(">iii", cout, cin, k))
    blob.append(q.numpy().astype(np.int8).tobytes())
    blob.append(np.asarray(scale.numpy(), ">f4").tobytes())
    blob.append(np.asarray(b.numpy(), ">f4").tobytes())
data = b"".join(blob)
open(out_bin, "wb").write(data)
print("layers", len(convs), "bytes", len(data))

# Build a BN-free float model with the dequantized weights to measure int8 impact
qmodel = PageNet()
qmodel.load_state_dict(model.state_dict())
for (m, w, b), qm in zip(deq, [x for x in qmodel.modules() if isinstance(x, nn.Conv2d)]):
    qm.weight.data = w.float()
    qm.bias = nn.Parameter(b.float())
for bn in [x for x in qmodel.modules() if isinstance(x, nn.BatchNorm2d)]:
    bn.running_mean.zero_(); bn.running_var.fill_(1 - bn.eps); bn.weight.data.fill_(1); bn.bias.data.zero_()
qmodel.eval()
a = eval_samples(model, "cpu")
q = eval_samples(qmodel, "cpu")
for k in a:
    print(f"{k} float {a[k]:.3f} int8 {q[k]:.3f}")

# Parity vector: synthetic input -> expected probabilities (int8 model)
rng = np.random.RandomState(3)
pix = rng.randint(0, 256, (SIZE, SIZE, 3)).astype(np.uint8)
pix[40:180, 50:170] = 230
x = torch.from_numpy((pix.astype(np.float32) - 127.5) / 127.5).permute(2, 0, 1)[None]
qmodel.eval()  # eval_samples leaves models in train mode
with torch.no_grad():
    p = torch.sigmoid(qmodel(x))[0, 0].numpy()
with open(out_ref, "wb") as f:
    f.write(struct.pack(">ii", SIZE, SIZE))
    f.write(pix.tobytes())
    f.write(np.asarray(p, ">f4").tobytes())
print("ref written", p.shape, float(p.mean()))
