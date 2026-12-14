"""Deterministic textured surfaces to exercise decode/cache without private artwork."""
from pathlib import Path
from PIL import Image, ImageDraw
import random
out=Path(__file__).resolve().parents[1]/'performance_flutter/fixtures'
out.mkdir(exist_ok=True)
for i in range(96):
    rng=random.Random(i)
    sky=(rng.randrange(25,150),rng.randrange(45,160),rng.randrange(75,195))
    im=Image.new('RGB',(640,360))
    d=ImageDraw.Draw(im)
    for y in range(360):
        d.line((0,y,640,y),tuple(int(c*(1-y/480)) for c in sky))
    x=rng.randrange(180,550)
    d.ellipse((x-65,55,x+65,185),fill=(255,221,167))
    for j in range(4):
        pts=[(x,rng.randrange(95,205)+41*j) for x in range(0,681,40)]
        d.polygon(pts+[(680,360),(0,360)],tuple(int(c*(.63-.14*j)) for c in sky))
    im.save(out/f'{i}.jpg',quality=91)
