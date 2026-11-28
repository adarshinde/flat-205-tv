"""Crop the picked photos to 1920x1080, darken each mood for legibility, write wallpapers/, credits and the moods JSON."""
import json, os, re, glob
import numpy as np
from PIL import Image, ImageFilter

THEME = os.path.expanduser("~/tv-theme")
PICKS = {  # mood: [(category, index, darkness 0..1)]
    "afternoon": [("day", i, 0.22) for i in (5, 12, 15, 16, 17, 18)],
    "evening":   [("sunset2", i, 0.32) for i in (5, 7, 8, 18, 20, 22)] + [("sunset", 18, 0.32)],
    "night":     [("night", i, 0.38) for i in (0, 4, 14, 17, 20, 22, 24, 29)],
}
W, H = 1920, 1080
y = np.linspace(0, 1, H, dtype=np.float32)[:, None, None]
# extra shade where the clock (top) and the cards (upper middle) sit, lighter towards the dock
shade_curve = 0.18 * np.clip(1 - y / 0.65, 0, 1)

for f in glob.glob(f"{THEME}/wallpapers/*"): os.remove(f)
moods, credits = {}, []
for mood, picks in PICKS.items():
    for cat, idx, dark in picks:
        meta = {os.path.basename(d["file"]): d for d in json.load(open(f"dl/{cat}.json"))}
        d = meta[f"{idx:02d}.jpg"]
        im = Image.open(d["file"]).convert("RGB")
        if mood == "night": im = im.filter(ImageFilter.GaussianBlur(2.2))   # star fields and nebulae are busy behind text
        s = max(W / im.width, H / im.height)
        im = im.resize((round(im.width * s), round(im.height * s)), Image.LANCZOS)
        l, t = (im.width - W) // 2, (im.height - H) // 2
        a = np.asarray(im.crop((l, t, l + W, t + H)), np.float32)
        a = a * (1 - dark) * (1 - shade_curve)
        slug = re.sub(r"[^a-z0-9]+", "-", d["title"][5:].rsplit(".", 1)[0].lower()).strip("-")[:40]
        name = f"{mood[:2]}-{idx:02d}-{slug}.jpg"
        Image.fromarray(np.clip(a, 0, 255).astype(np.uint8)).save(f"{THEME}/wallpapers/{name}", quality=90)
        moods.setdefault(mood, []).append(name)
        credits.append(f"| {name} | [{d['title'][5:]}]({d['page']}) | {d['artist'] or 'see source'} | {d['license']} |")

open(f"{THEME}/CREDITS.md", "w").write(
    "# Wallpaper credits\n\nFrom Wikimedia Commons, cropped to 1920x1080 and darkened for legibility. Not MIT: each picture "
    "keeps its own licence.\n\n| File | Source | Author | Licence |\n|---|---|---|---|\n" + "\n".join(credits) + "\n")
cfg = json.load(open(f"{THEME}/config.json"))
cfg["wallpaper_moods"] = {"morning": moods["afternoon"], **moods}
cfg.update({"wallpaper": True, "wallpaper_rotation_minutes": 45, "wallpaper_order": "shuffle", "wallpaper_dim": 0, "sky_intensity": 0})
json.dump(cfg, open(f"{THEME}/config.json", "w"), indent=2)
print({k: len(v) for k, v in moods.items()}, sum(os.path.getsize(p) for p in glob.glob(f"{THEME}/wallpapers/*")) // 1024, "KB")
