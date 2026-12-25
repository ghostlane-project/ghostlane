# lime.py <png> <x> <y> <w> <h>: the middle of the lime dot of the app's mark inside a part of the picture, or nothing
import sys
from PIL import Image
f, x, y, w, h = sys.argv[1], *map(int, sys.argv[2:6])
im = Image.open(f).convert('RGB')
p = [(i, j) for i in range(x, min(x + w, im.width)) for j in range(y, min(y + h, im.height))
     if (lambda c: c[1] > 170 and c[1] - c[2] > 80 and c[1] - c[0] > 25 and c[0] > 90)(im.getpixel((i, j)))]
if p: print(sum(i for i, _ in p) // len(p), sum(j for _, j in p) // len(p))
