"""Tiny page-segmentation net. Only ops the pure-Kotlin runtime implements:
conv (regular / depthwise / 1x1) + folded BN, ReLU, bilinear x2 upsample, add, concat, global mean."""
import torch
import torch.nn as nn
import torch.nn.functional as F

SIZE = 224


def cbr(cin, cout, k=1, s=1, groups=1, act=True):
    layers = [nn.Conv2d(cin, cout, k, s, k // 2, groups=groups, bias=False), nn.BatchNorm2d(cout)]
    if act:
        layers.append(nn.ReLU(inplace=True))
    return nn.Sequential(*layers)


class IR(nn.Module):
    """Inverted residual: 1x1 expand, 3x3 depthwise (stride s), 1x1 project."""

    def __init__(self, cin, cout, exp, s=1):
        super().__init__()
        self.res = s == 1 and cin == cout
        self.expand = cbr(cin, exp, 1)
        self.dw = cbr(exp, exp, 3, s, groups=exp)
        self.project = cbr(exp, cout, 1, act=False)

    def forward(self, x):
        y = self.project(self.dw(self.expand(x)))
        return x + y if self.res else y


class Up(nn.Module):
    def __init__(self, cin, cskip, cout):
        super().__init__()
        self.mix = cbr(cin + cskip, cout, 1)
        self.dw = cbr(cout, cout, 3, groups=cout)
        self.pw = cbr(cout, cout, 1)

    def forward(self, x, skip):
        x = F.interpolate(x, scale_factor=2, mode="bilinear", align_corners=False)
        x = torch.cat([x, skip], 1)
        return self.pw(self.dw(self.mix(x)))


class PageNet(nn.Module):
    def __init__(self):
        super().__init__()
        self.stem = cbr(3, 16, 3, 2)                       # 112
        self.s1 = nn.Sequential(cbr(16, 16, 3, groups=16), cbr(16, 16, 1))
        self.s2 = nn.Sequential(IR(16, 24, 48, 2), IR(24, 24, 72))        # 56
        self.s3 = nn.Sequential(IR(24, 32, 72, 2), IR(32, 32, 96))        # 28
        self.s4 = nn.Sequential(IR(32, 64, 128, 2), IR(64, 64, 192), IR(64, 64, 192))  # 14
        self.s5 = nn.Sequential(IR(64, 96, 256, 2), IR(96, 96, 288), IR(96, 96, 288))  # 7
        self.ctx = nn.Sequential(nn.Conv2d(96, 96, 1), nn.ReLU(inplace=True))
        self.u4 = Up(96, 64, 64)
        self.u3 = Up(64, 32, 32)
        self.u2 = Up(32, 24, 24)
        self.u1 = Up(24, 16, 16)
        self.head = nn.Conv2d(16, 1, 3, 1, 1)

    def forward(self, x):
        x0 = self.s1(self.stem(x))
        x1 = self.s2(x0)
        x2 = self.s3(x1)
        x3 = self.s4(x2)
        x4 = self.s5(x3)
        x4 = x4 + self.ctx(x4.mean((2, 3), keepdim=True))
        y = self.u4(x4, x3)
        y = self.u3(y, x2)
        y = self.u2(y, x1)
        y = self.u1(y, x0)
        return self.head(y)                              # logits at SIZE / 2


if __name__ == "__main__":
    m = PageNet()
    print(sum(p.numel() for p in m.parameters()), "params")
    macs = 0
    def hook(mod, inp, out):
        global macs
        macs += out.numel() * mod.in_channels // mod.groups * mod.kernel_size[0] * mod.kernel_size[1]
    for mod in m.modules():
        if isinstance(mod, nn.Conv2d):
            mod.register_forward_hook(hook)
    m(torch.zeros(1, 3, SIZE, SIZE))
    print(macs / 1e6, "MMAC")
