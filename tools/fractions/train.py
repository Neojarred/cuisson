"""Trains the small model that finds printed fractions in a line of text.

Everything it learns from is drawn here: random recipe-like lines in the fonts installed on this
machine, bent, blurred and dimmed the way a photo does. One label per four columns of pixels:
which fraction is printed there, or none.
"""
import glob, random, sys
import numpy as np, torch, torch.nn as nn, torch.nn.functional as F
from PIL import Image, ImageDraw, ImageFont, ImageFilter
from fontTools.ttLib import TTFont, TTCollection

FR = "¼½¾⅓⅔⅛⅜⅝⅞"
H = 48
TEST = ("Baskerville", "GillSans", "Georgia", "Palatino")   # never trained on

def fonts():
    out = []
    for p in sorted(sum([glob.glob(d + "/**/*." + e, recursive=True) for d in ("/System/Library/Fonts", "/Library/Fonts") for e in ("ttf", "ttc", "otf")], [])):
        try:
            faces = TTCollection(p).fonts if p.endswith("ttc") else [TTFont(p, lazy=True)]
        except Exception: continue
        for i, f in enumerate(faces):
            try:
                cm = f.getBestCmap() or {}
                name = f["name"].getDebugName(4) or ""
            except Exception: continue
            have = [c for c in FR if ord(c) in cm]
            if len(have) < 3 or not all(ord(c) in cm for c in "abcéèàœ0123456789/,"): continue
            if any(b in name for b in ("Emoji", "Symbol", "Wingding", "Braille", "LastResort", "Mono", "Courier")): continue
            out.append((p, i, name, have))
    return out

WORDS = ("tsp tbsp cup cups teaspoon of salt sugar flour butter litre de lait cuillère à café soupe citron oignon bouquet "
         "beurre farine l'ail d'huile poivre oz lb kg g ml cl water, finely chopped and stir (about) persil minutes ¾").split()[:-1]
LETTERS = "aaabcdeeeeefghiiijkllmmnnnnoooppqrrssstttuuuvvwxyzéèàçœ" + "'’,.-"
def text(have):
    r = random.random(); w = lambda n: " ".join(random.choice(WORDS) for _ in range(n)); f = random.choice(have); n = str(random.randint(1, 12))
    if r < .22: return f"{f} {w(random.randint(1,4))}"
    if r < .40: return f"{n}{random.choice(['',' ',''])}{f} {w(random.randint(1,4))}"
    if r < .48: return f"{w(random.randint(1,3))} {n if random.random()<.4 else ''}{f} {w(2)}"
    if r < .53: return f"{f}{random.choice(['-','–',' to ',' à '])}{random.choice(have)} {w(2)}"
    if r < .66: return random.choice([f"{random.choice('1235')}/{random.choice('2348')}", str(random.randint(1, 99)), f"{random.randint(1,9)}%", f"{n} {random.choice('123')}/{random.choice('234')}", f"{random.randint(1,30)}0 °C", f"{random.randint(1,20)} x {random.randint(1,9)}"]) + " " + w(random.randint(1, 4))
    # Everything else a page says, capitals above all: N, M and V in a display face look like fractions.
    t = w(random.randint(2, 6)) if random.random() < .4 else " ".join("".join(random.choice(LETTERS) for _ in range(random.randint(2, 9))) for _ in range(random.randint(1, 5)))
    if random.random() < .5: t = t.upper() if random.random() < .7 else t.title()
    return t

cache = {}
def font(spec, size):
    k = (spec[0], spec[1], size)
    if len(cache) > 60: cache.clear()
    if k not in cache: cache[k] = ImageFont.truetype(spec[0], size, index=spec[1])
    return cache[k]

def sample(spec, W=384, hard=1.0):
    size = random.choice([56, 64, 72]); f = font(spec, size); s = text(spec[3])
    up = 2 * H; im = Image.new("L", (W * 4, 200), 255); d = ImageDraw.Draw(im); x = 40.0; spans = []
    for run in __import__("re").findall(f"[{FR}]|[^{FR}]+", s):
        a = d.textlength(run, font=f)
        d.text((x, 60), run, font=f, fill=0)
        if run in FR: spans.append((x, x + a, FR.index(run) + 1))
        x += a
    bb = Image.eval(im, lambda v: 255 - v).getbbox()
    asc, desc = f.getmetrics(); top = bb[1]; bot = bb[3]; tall = bot - top
    # how a line is cut out of a photo: some paper above and below, never quite the same
    y0 = top - tall * random.uniform(.10, .45); y1 = bot + tall * random.uniform(.10, .45); x0 = bb[0] - tall * random.uniform(0, .5)
    k = H / (y1 - y0) * random.uniform(.92, 1.08); squeeze = k * random.uniform(.88, 1.12)
    th = random.gauss(0, .012) * hard; sh = random.gauss(0, .08) * hard
    im = im.transform((W, H), Image.AFFINE, (1 / squeeze, sh, x0, th, H / (H * k) if k else 1, y0), Image.BICUBIC, fillcolor=255)
    lab = np.zeros(W // 4, np.int64)
    for a, b, c in spans:
        i0 = (a - x0) * squeeze; i1 = (b - x0) * squeeze
        for t in range(W // 4):
            if i0 + 1 <= t * 4 + 2 <= i1 - 1: lab[t] = c
    if random.random() < .5: # a far-away photo
        z = random.uniform(.4, .9); im = im.resize((int(W * z), int(H * z)), Image.BILINEAR).resize((W, H), Image.BICUBIC)
    im = im.filter(ImageFilter.GaussianBlur(random.uniform(0, 1.3) * hard))
    a = np.asarray(im, np.float32) / 255
    ink = random.uniform(0, .5); paper = random.uniform(max(.55, ink + .25), 1); a = ink + a * (paper - ink)
    a = a * np.linspace(random.uniform(.8, 1), random.uniform(.8, 1), W, dtype=np.float32)[None] + np.random.normal(0, random.uniform(0, .04), (H, W)).astype(np.float32)
    if random.random() < .05: a = 1 - a
    return np.clip(a, 0, 1), lab

class Net(nn.Module):
    def __init__(s):
        super().__init__()
        def b(i, o, st, k=3): return nn.Sequential(nn.Conv2d(i, o, k, st, k // 2, bias=False), nn.BatchNorm2d(o), nn.ReLU())
        s.f = nn.Sequential(b(1, 16, 1), b(16, 24, 2), b(24, 32, 1), b(32, 48, 2), b(48, 48, 1), b(48, 64, (2, 1)), b(64, 64, 1), b(64, 96, (2, 1)))
        s.g = nn.Sequential(nn.Conv2d(96, 96, (3, 5), 1, (0, 2)), nn.ReLU(), nn.Dropout(.1), nn.Conv2d(96, len(FR) + 1, 1))
    def forward(s, x):
        # every line to the same contrast, whatever the light was
        m = x.mean((2, 3), keepdim=True); x = (x - m) / (((x - m) ** 2).mean((2, 3), keepdim=True).sqrt() + 1e-3)
        return F.softmax(s.g(s.f(x))[:, :, 0], 1).transpose(1, 2)

def bounded(pool, make, steps, ahead=24):
    """Never more than [ahead] batches waiting. Left to itself the pool drew all of them, 40 GB."""
    from collections import deque
    waiting = deque()
    for i in range(1, steps + 1):
        waiting.append(pool.apply_async(make, (i,)))
        if len(waiting) >= ahead: yield waiting.popleft().get()
    while waiting: yield waiting.popleft().get()

if __name__ == "__main__":
    import multiprocessing as mp
    allf = fonts(); tr = [f for f in allf if not any(t in f[2] for t in TEST)]; te = [f for f in allf if any(t in f[2] for t in TEST)]
    # by family, so that one family with forty weights does not count forty times
    fam = {}
    for f in tr: fam.setdefault(f[0], []).append(f)
    fams = list(fam.values()); print(len(tr), "faces in", len(fams), "files;", len(te), "kept for testing", flush=True)
    def batch(seed, n=64, test=False):
        random.seed(seed); np.random.seed(seed % 2**31)
        xs = [sample(random.choice(te) if test else random.choice(random.choice(fams))) for _ in range(n)]
        return np.stack([x[0] for x in xs])[:, None], np.stack([x[1] for x in xs])
    globals()["batch"] = batch; batch.__qualname__ = "batch"
    ctx = mp.get_context("fork"); pool = ctx.Pool(6)
    dev = "mps" if torch.backends.mps.is_available() else "cpu"; net = Net().to(dev); steps = int(sys.argv[2]) if len(sys.argv) > 2 else 6000
    opt = torch.optim.AdamW(net.parameters(), 2e-3, weight_decay=1e-4); sch = torch.optim.lr_scheduler.OneCycleLR(opt, 3e-3, total_steps=steps)
    w = torch.ones(len(FR) + 1, device=dev); w[0] = 1.
    for i, (x, y) in enumerate(bounded(pool, batch, steps)):
        p = net(torch.from_numpy(x).to(dev)); loss = F.nll_loss((p + 1e-7).log().transpose(1, 2), torch.from_numpy(y).to(dev), w)
        opt.zero_grad(); loss.backward(); opt.step(); sch.step()
        if (i + 1) % 1000 == 0: print(i + 1, round(loss.item(), 4), flush=True)
    net.eval(); X, Y = batch(10**6, 1500, True)
    with torch.no_grad(): P = torch.cat([net(torch.from_numpy(X[i:i+100]).to(dev)).cpu() for i in range(0, 1500, 100)]).numpy()
    A = P.argmax(2); print("columns right on fonts never seen:", round((A == Y).mean(), 4), " on fractions:", round((A == Y)[Y > 0].mean(), 4), " false:", round((A > 0)[Y == 0].mean(), 5))
    net.cpu(); torch.save(net.state_dict(), "frac.pt")
    torch.onnx.export(net, torch.zeros(1, 1, H, 384), sys.argv[1], input_names=["line"], output_names=["columns"], dynamic_axes={"line": {3: "w"}, "columns": {1: "t"}}, opset_version=17, dynamo=False)
