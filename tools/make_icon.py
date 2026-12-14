from PIL import Image, ImageDraw, ImageFilter
import math, os

SS, S = 4, 432
W = S * SS
out = "app/src/main/res"

def lerp(a,b,t): return a+(b-a)*t
def grad(size, c0, c1):
    img = Image.new("RGB",(size,size)); px = img.load()
    for y in range(size):
        for x in range(size):
            t = (x+y)/(2*(size-1))
            px[x,y] = tuple(int(lerp(c0[i],c1[i],t)) for i in range(3))
    return img

BG0,BG1 = (12,10,24),(30,22,58)
FG0,FG1 = (138,104,255),(48,226,214)

bg = grad(W,BG0,BG1).convert("RGBA")

side = int(W*0.50)
x0 = (W-side)//2; y0 = x0
x1 = x0+side;     y1 = y0+side
cx = x0+side//2;  cy = y0+side//2
R  = side//2                       # 右侧半圆半径
RL = int(side*0.15)                # 左侧方角圆角
N  = 64

pts = []
# 左上圆角
for i in range(N+1):
    a = math.pi + (math.pi/2)*i/N          # 180° → 270°
    pts.append((x0+RL+RL*math.cos(a), y0+RL+RL*math.sin(a)))
# 上边 → 右半圆 → 下边
for i in range(N*2+1):
    a = -math.pi/2 + math.pi*i/(N*2)       # -90° → +90°
    pts.append((cx+R*math.cos(a), cy+R*math.sin(a)))
# 左下圆角
for i in range(N+1):
    a = math.pi/2 + (math.pi/2)*i/N        # 90° → 180°
    pts.append((x0+RL+RL*math.cos(a), y1-RL+RL*math.sin(a)))

mask = Image.new("L",(W,W),0)
ImageDraw.Draw(mask).polygon(pts, fill=255)

shape = grad(W,FG0,FG1).convert("RGBA")
shape.putalpha(mask)

hl = Image.new("L",(W,W),0)
ImageDraw.Draw(hl).ellipse([x0-int(side*0.20), y0-int(side*0.45),
                            x0+int(side*0.80), y0+int(side*0.50)], fill=55)
hl = hl.filter(ImageFilter.GaussianBlur(side*0.14))
hl = Image.composite(hl, Image.new("L",(W,W),0), mask)
white = Image.new("RGBA",(W,W),(255,255,255,0)); white.putalpha(hl)
shape = Image.alpha_composite(shape, white)

canvas = Image.alpha_composite(bg, shape)

DENS = {"mdpi":1.0,"hdpi":1.5,"xhdpi":2.0,"xxhdpi":3.0,"xxxhdpi":4.0}
fg = Image.new("RGBA",(W,W),(0,0,0,0)); fg.paste(shape,(0,0),shape)
for dp,scale in DENS.items():
    p=out+"/mipmap-"+dp; os.makedirs(p,exist_ok=True)
    # 自适应图标的两层：108dp 画布
    px108=int(108*scale)
    fg.resize((px108,px108),Image.LANCZOS).save(p+"/ic_launcher_foreground.png")
    bg.resize((px108,px108),Image.LANCZOS).save(p+"/ic_launcher_background.png")
    # 旧式整图标：48dp 基准
    px48=int(48*scale)
    canvas.resize((px48,px48),Image.LANCZOS).save(p+"/ic_launcher.png")
    canvas.resize((px48,px48),Image.LANCZOS).save(p+"/ic_launcher_round.png")
os.makedirs(out+"/mipmap-anydpi-v26", exist_ok=True)

xml='''<?xml version="1.0" encoding="utf-8"?>
<adaptive-icon xmlns:android="http://schemas.android.com/apk/res/android">
    <background android:drawable="@mipmap/ic_launcher_background"/>
    <foreground android:drawable="@mipmap/ic_launcher_foreground"/>
</adaptive-icon>
'''
for n in ("ic_launcher.xml","ic_launcher_round.xml"):
    open(out+"/mipmap-anydpi-v26/"+n,"w").write(xml)

canvas.resize((512,512),Image.LANCZOS).save("/tmp/xingbian-icon.png")
canvas.resize((192,192),Image.LANCZOS).save("/tmp/xingbian-icon-192.png")
print("ok")
