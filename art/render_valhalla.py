"""Generate ValhallaTV artwork from the approved, unmodified master emblem."""
from pathlib import Path
from PIL import Image, ImageDraw, ImageFont

root = Path(__file__).resolve().parent.parent
res = root / "app/src/main/res"
im = Image.open(root / "art/valhalla-emblem.webp").convert("RGB")
font_path = "/usr/share/fonts/truetype/dejavu/DejaVuSerif-Bold.ttf"

def save(img, relative):
    p = res / relative
    p.parent.mkdir(parents=True, exist_ok=True)
    if p.suffix == ".webp":
        img.save(p, quality=94, method=6)
    else:
        img.save(p, optimize=True)

def resize(size):
    return im.resize((size, size), Image.Resampling.LANCZOS)

for density, size in (("mdpi",48),("hdpi",72),("xhdpi",96),("xxhdpi",144),("xxxhdpi",192)):
    save(resize(size), f"mipmap-{density}/ic_launcher.png")

for light, suffix in ((False,""), (True,"_on_light")):
    w,h=640,144
    result=Image.new("RGBA",(w,h),(0,0,0,0))
    result.paste(resize(h),(0,0))
    draw=ImageDraw.Draw(result)
    font=ImageFont.truetype(font_path,int(h*.38))
    while draw.textlength("VALHALLATV",font=font)>w-h-h*.15:
        font=ImageFont.truetype(font_path,font.size-1)
    draw.text((h+h*.12,h/2),"VALHALLATV",font=font,fill="#775021" if light else "#EACD94",anchor="lm")
    save(result,f"drawable-nodpi/valhalla_wordmark{suffix}.png")

banner=Image.new("RGB",(640,360),"#151719")
banner.paste(resize(240),(20,60))
ImageDraw.Draw(banner).text((278,180),"VALHALLATV",font=ImageFont.truetype(font_path,34),fill="#EACD94",anchor="lm")
save(banner,"drawable-xhdpi/banner.png")

# The 132px square fits inside Android 12's 192px diameter safe circle.
splash=Image.new("RGBA",(288,288),(0,0,0,0))
splash.paste(resize(132),(78,78))
save(splash,"drawable-nodpi/valhalla_splash_art.png")
save(resize(512),"drawable-nodpi/valhalla_emblem.webp")
