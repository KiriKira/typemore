"""Makes the launcher icon from a square picture with a transparent background (needs Pillow and numpy).

    scripts/icon.py docs/art/icon-w3f-blonde.webp ic_launcher
    scripts/icon.py docs/art/icon-w4d-silver.webp ic_launcher_silver
"""
import pathlib, sys
import numpy as np
from PIL import Image

N = 432          # an adaptive icon layer: 108 dp at 4 px per dp
SIZE = 84 * 4    # launchers show the middle 72 dp at most, so the picture's own cut edges stay out of sight
src = Image.open(sys.argv[1]).convert('RGBA').convert('RGBa').resize((SIZE, SIZE), Image.LANCZOS).convert('RGBA')
color = Image.new('RGBA', (N, N)); color.paste(src, ((N - SIZE) // 2, (N - SIZE) // 2 + 4))
# Themed icons are drawn in one colour through this layer's opacity: the darker the picture, the more of it.
a = np.asarray(color).astype('f4'); light = a[..., :3] @ [.299, .587, .114] / 255
mono = np.zeros((N, N, 4), 'u1'); mono[..., 3] = np.clip((0.80 - light) / 0.45, 0, 1) * a[..., 3]
out = pathlib.Path(__file__).parent.parent / 'app/src/main/res/drawable-xxxhdpi'; out.mkdir(exist_ok=True)
color.save(out / (sys.argv[2] + '_fg.webp'), quality=92, method=6)
Image.fromarray(mono).save(out / (sys.argv[2] + '_mono.webp'), quality=90, method=6)
