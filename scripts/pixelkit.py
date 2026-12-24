"""Drawing with curves on a pixel grid, for scripts/pixel.py and scripts/pixel_silver.py (needs Pillow).

A curve is a list of points; the third value of a point makes it a corner. A tone is a position in the ramp of a material: 0 the
lightest, the last one its outline."""
import math, os
from PIL import Image, ImageDraw
W, H = 61, 90
def grid(w, h):
    """The size of a part from now on."""
    global W, H; W, H = w, h
def ramp(*c): return [tuple(int(v[k:k + 2], 16) for k in (0, 2, 4)) for v in c]
def spline(pts, closed=True, n=12):
    """Catmull-Rom through the points, straight into and out of corners."""
    P = [p[:2] for p in pts]; K = [len(p) > 2 for p in pts]; out = []; m = len(P)
    for i in range(m if closed else m - 1):
        a, b = P[i], P[(i + 1) % m]; z = P[i - 1] if (closed or i) and not K[i] else a; y = P[(i + 2) % m] if (closed or i + 2 < m) and not K[(i + 1) % m] else b
        for k in range(n):
            t = k / n; out.append(tuple(.5 * (2 * a[d] + (b[d] - z[d]) * t + (2 * z[d] - 5 * a[d] + 4 * b[d] - y[d]) * t * t + (3 * a[d] - z[d] - 3 * b[d] + y[d]) * t ** 3) for d in (0, 1)))
    return out + ([] if closed else [P[-1]])
def shape(*pts):
    """The pixels at least half inside a closed curve."""
    S = 8; i = Image.new('L', (W * S, H * S)); ImageDraw.Draw(i).polygon([(x * S, y * S) for x, y in spline(pts)], fill=255); p = i.resize((W, H), Image.BOX).load()
    return {(x, y) for x in range(W) for y in range(H) if p[x, y] >= 128}
def stroke(*pts):
    """One pixel wide, without corners that are filled in."""
    c = spline(pts, False, 40); out = []
    for x, y in c:
        q = (math.floor(x), math.floor(y))
        if not out or out[-1] != q: out.append(q)
    n = 1
    while n < len(out) - 1:
        a, b, d = out[n - 1], out[n], out[n + 1]
        if abs(a[0] - d[0]) == 1 and abs(a[1] - d[1]) == 1 and (a[0] == b[0] or a[1] == b[1]) and (b[0] == d[0] or b[1] == d[1]): out.pop(n)
        else: n += 1
    return set(out)
def flip(m): return {(W - 1 - x, y) for x, y in m}
def near(m, dx, dy): return {(x + dx, y + dy) for x, y in m}
def edge(m): return {(x, y) for x, y in m if any(q not in m for q in ((x - 1, y), (x + 1, y), (x, y - 1), (x, y + 1)))}

class Part:
    def __init__(self): self.p = {}
    def paint(self, m, colour):
        for q in m: self.p[q] = colour
        return self
    def tone(self, m, r, f):
        """[f] gives a tone for (u, v, x, y): u and v run from 0 to 1 across and down the shape."""
        rows, cols = {}, {}
        for x, y in m: a, b = rows.get(y, (x, x)); rows[y] = (min(a, x), max(b, x)); a, b = cols.get(x, (y, y)); cols[x] = (min(a, y), max(b, y))
        for x, y in m:
            a, b = rows[y]; c, d = cols[x]; t = f((x - a + .5) / (b - a + 1), (y - c + .5) / (d - c + 1), x + .5, y + .5); self.p[x, y] = r[max(0, min(len(r) - 1, round(t)))]
        return self
    def lined(self, m, r, f, line=None): return self.tone(m, r, f).paint(edge(m), line or r[-1])
    def put(self, o, only=None):
        for q, c in o.p.items():
            if only is None or q in only: self.p[q] = c
        return self
    def flipped(self): o = Part(); o.p = {(W - 1 - x, y): c for (x, y), c in self.p.items()}; return o
    def without(self, m):
        for q in m: self.p.pop(q, None)
        return self
    def image(self):
        i = Image.new('RGBA', (W, H))
        for (x, y), c in self.p.items():
            if 0 <= x < W and 0 <= y < H: i.putpixel((x, y), c + (255,))
        return i
def typed(x0, y0, r, rows):
    """Small things pixel by pixel: every digit is a tone."""
    p = Part()
    for y, l in enumerate(rows.split()):
        for x, c in enumerate(l):
            if c != '.': p.p[x0 + x, y0 + y] = r[int(c)]
    return p
def step(u, *at):
    """How many of the thresholds u has passed."""
    return sum(u >= a for a in at)

def write(parts, name):
    """The parts side by side, as res/drawable-nodpi/[name].png."""
    out = Image.new('RGBA', (W * len(parts), H))
    for n, p in enumerate(parts.values()): out.paste(p.image(), (n * W, 0))
    d = os.path.join(os.path.dirname(os.path.abspath(__file__)), '../app/src/main/res/drawable-nodpi'); os.makedirs(d, exist_ok=True); out.save(d + '/' + name + '.png', optimize=True)
def pose(parts, names, dots, last=''):
    """Some parts on top of each other, single pixels, and what lies over those."""
    i = Image.new('RGBA', (W, H))
    for n in names.split(): i.alpha_composite(parts[n].image())
    for q, c in dots.items(): i.putpixel(q, c + (255,))
    for n in last.split(): i.alpha_composite(parts[n].image())
    return i
def preview(path, poses, s=14):
    out = Image.new('RGBA', (W * s * len(poses), H * s), (222, 236, 245, 255))
    for n, i in enumerate(poses): i = i.resize((W * s, H * s), 0); out.alpha_composite(i, (n * W * s, 0))
    out.save(path)
