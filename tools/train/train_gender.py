"""Train a phone-scale face gender classifier on FairFace (CC BY 4.0) for HalalBlur.

Input:  96x96 RGB face crop, values 0..255 (the app's crop: square of 1.5 x face size, centred on the face).
Output: one logit, log-odds that the face is male. Normalisation is inside the exported graph.
"""
import io, os, sys, time, random, math, types
# This Python build lacks lzma; torchvision only needs it for .xz datasets, which are not used here.
try:
    import lzma  # noqa: F401
except ImportError:
    _lz = types.ModuleType("lzma"); _lz.open = None; sys.modules["lzma"] = _lz
import numpy as np, pandas as pd, torch, torch.nn as nn, torchvision
from PIL import Image, ImageFilter
from torch.utils.data import Dataset, DataLoader
torch.set_num_threads(os.cpu_count())
HERE = os.path.dirname(os.path.abspath(__file__)); FF = os.path.join(HERE, '..', 'fairface')
SIZE = 96
EPOCHS = int(os.environ.get('EPOCHS', 8)); ARCH = os.environ.get('ARCH', 'small')

def degrade(img: Image.Image, train: bool) -> Image.Image:
    """Make a FairFace photo look like a face sampled from a phone screen."""
    if train:
        # Detector jitter: small shifts and scale changes of the face crop.
        w, h = img.size; s = random.uniform(0.85, 1.05); cw = int(w * s)
        dx = random.randint(-int(0.06 * w), int(0.06 * w)); dy = random.randint(-int(0.06 * h), int(0.06 * h))
        x0 = (w - cw) // 2 + dx; y0 = (h - cw) // 2 + dy
        img = img.crop((x0, y0, x0 + cw, y0 + cw))
        if random.random() < 0.5: img = img.transpose(Image.FLIP_LEFT_RIGHT)
        # Faces on the analysis grid are often only 20-80 px wide.
        small = random.choice([random.randint(20, 48), random.randint(40, 96)])
        img = img.resize((small, small), Image.BILINEAR)
        if random.random() < 0.3: img = img.filter(ImageFilter.GaussianBlur(random.uniform(0.3, 1.0)))
        if random.random() < 0.5:
            buf = io.BytesIO(); img.save(buf, 'JPEG', quality=random.randint(30, 90)); img = Image.open(buf).convert('RGB')
    else:
        img = img.resize((48, 48), Image.BILINEAR)  # fixed, typical phone face size for validation
    return img.resize((SIZE, SIZE), Image.BILINEAR)

COLOR = torchvision.transforms.ColorJitter(0.4, 0.4, 0.5, 0.05)

class FairFace(Dataset):
    def __init__(self, frames, train):
        self.df = pd.concat(frames, ignore_index=True); self.train = train
    def __len__(self): return len(self.df)
    def __getitem__(self, i):
        r = self.df.iloc[i]
        img = Image.open(io.BytesIO(r['image']['bytes'])).convert('RGB')
        img = degrade(img, self.train)
        if self.train:
            img = COLOR(img)
            if random.random() < 0.05: img = img.convert('L').convert('RGB')
        x = torch.from_numpy(np.asarray(img, dtype=np.float32).transpose(2, 0, 1).copy())  # 0..255
        return x, torch.tensor([1.0 - float(r['gender'])])  # FairFace: 0 = Male, 1 = Female -> male = 1

class GenderNet(nn.Module):
    """Takes 0..255 RGB like the InsightFace model, so the app's preprocessing is unchanged."""
    def __init__(self):
        super().__init__()
        if ARCH == 'large':
            m = torchvision.models.mobilenet_v3_large(weights='IMAGENET1K_V1')
        else:
            m = torchvision.models.mobilenet_v3_small(weights='IMAGENET1K_V1')
        m.classifier[-1] = nn.Linear(m.classifier[-1].in_features, 1)
        self.net = m
        self.register_buffer('mean', torch.tensor([0.485, 0.456, 0.406]).view(1, 3, 1, 1) * 255)
        self.register_buffer('std', torch.tensor([0.229, 0.224, 0.225]).view(1, 3, 1, 1) * 255)
    def forward(self, x): return self.net((x - self.mean) / self.std)

def main():
    train_files = sorted(f for f in os.listdir(FF) if f.startswith('train-'))
    tr = FairFace([pd.read_parquet(os.path.join(FF, f)) for f in train_files], True)
    va_df = pd.read_parquet(os.path.join(FF, 'val.parquet')).sample(n=3000, random_state=1)
    va = FairFace([va_df], False)
    print(f'train {len(tr)}  val {len(va)}  arch {ARCH}  epochs {EPOCHS}', flush=True)
    dl = DataLoader(tr, batch_size=128, shuffle=True, num_workers=4, persistent_workers=True, drop_last=True)
    dv = DataLoader(va, batch_size=256, num_workers=4)
    model = GenderNet()
    head = list(model.net.classifier.parameters()); hid = {id(p) for p in head}
    body = [p for p in model.parameters() if id(p) not in hid and p.requires_grad]
    opt = torch.optim.AdamW([{'params': body, 'lr': 1e-3}, {'params': head, 'lr': 2e-3}], weight_decay=1e-4)
    steps = EPOCHS * len(dl); sched = torch.optim.lr_scheduler.OneCycleLR(opt, max_lr=[1e-3, 2e-3], total_steps=steps, pct_start=0.1)
    lossf = nn.BCEWithLogitsLoss(); best = 0
    for ep in range(EPOCHS):
        model.train(); t0 = time.time(); tot = 0; n = 0
        for k, (x, y) in enumerate(dl):
            loss = lossf(model(x), y); opt.zero_grad(); loss.backward(); opt.step(); sched.step()
            tot += loss.item() * len(x); n += len(x)
            if k % 100 == 0: print(f'  ep {ep} step {k}/{len(dl)} loss {tot / n:.3f} {time.time() - t0:.0f}s', flush=True)
        model.eval(); correct = 0; m = 0
        with torch.no_grad():
            for x, y in dv:
                correct += ((model(x) > 0).float() == y).sum().item(); m += len(x)
        acc = correct / m
        print(f'epoch {ep}: train loss {tot / n:.3f}  val accuracy (48 px faces) {acc * 100:.1f}%  {time.time() - t0:.0f}s', flush=True)
        if acc > best:
            best = acc; torch.save(model.state_dict(), os.path.join(HERE, f'gender_{ARCH}.pt'))
    model.load_state_dict(torch.load(os.path.join(HERE, f'gender_{ARCH}.pt'))); model.eval()
    torch.onnx.export(model, torch.zeros(1, 3, SIZE, SIZE), os.path.join(HERE, f'halalblur_gender_{ARCH}.onnx'),
                      input_names=['data'], output_names=['male_logit'], dynamic_axes={'data': {0: 'n'}, 'male_logit': {0: 'n'}}, opset_version=13)
    print('best val accuracy', best, 'exported', flush=True)

if __name__ == '__main__': main()
