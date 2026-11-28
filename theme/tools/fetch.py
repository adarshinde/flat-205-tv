"""Download the 1920px renders of candidates into dl/<cat>/NN.jpg and write a contact sheet per category."""
import json, sys, time, urllib.request, os
from PIL import Image, ImageDraw
UA = {"User-Agent": "CleanYourTV-wallpapers/1.0 (personal TV theme)"}
cat, src, limit = sys.argv[1], sys.argv[2], int(sys.argv[3])
seen, items = set(), []
for line in open(src):
    d = json.loads(line)
    key = d["title"].rsplit(".", 1)[0]
    if key in seen or not d.get("thumb"): continue
    seen.add(key); items.append(d)
items = items[:limit]
os.makedirs(f"dl/{cat}", exist_ok=True)
meta = []
for i, d in enumerate(items):
    out = f"dl/{cat}/{i:02d}.jpg"
    if not os.path.exists(out):
        for attempt in range(3):
            try:
                data = urllib.request.urlopen(urllib.request.Request(d["thumb"], headers=UA), timeout=60).read(); break
            except Exception as e:
                time.sleep(4)
        else:
            continue
        open(out + ".raw", "wb").write(data)
        Image.open(out + ".raw").convert("RGB").save(out, quality=92); os.remove(out + ".raw")
        time.sleep(0.6)
    d["file"] = out; meta.append(d)
json.dump(meta, open(f"dl/{cat}.json", "w"), indent=1)
cols = 4; tw, th = 400, 225
rows = (len(meta) + cols - 1) // cols
sheet = Image.new("RGB", (cols * (tw + 10) + 10, rows * (th + 30) + 10))
dr = ImageDraw.Draw(sheet)
for i, d in enumerate(meta):
    im = Image.open(d["file"]); im.thumbnail((tw, th * 2))
    im = im.crop((0, 0, tw, min(th, im.height)))
    x, y = 10 + (i % cols) * (tw + 10), 10 + (i // cols) * (th + 30)
    sheet.paste(im, (x, y)); dr.text((x + 4, y + th + 6), f"{i:02d} {d['title'][5:45]}", fill=(220, 220, 220))
sheet.save(f"sheet-{cat}.jpg", quality=85)
print(cat, len(meta))
