"""Search Wikimedia Commons for wide, high-resolution, freely licensed photos; print candidates as JSON lines."""
import json, sys, urllib.parse, urllib.request, re

UA = {"User-Agent": "CleanYourTV-wallpapers/1.0 (personal TV theme)"}
OK = ("cc0", "public domain", "pd", "cc by", "cc-by")

def search(q, n=40):
    p = {"action": "query", "format": "json", "generator": "search", "gsrnamespace": 6, "gsrlimit": n,
         "gsrsearch": q, "prop": "imageinfo", "iiprop": "url|size|extmetadata", "iiurlwidth": 1920}
    url = "https://commons.wikimedia.org/w/api.php?" + urllib.parse.urlencode(p)
    d = json.load(urllib.request.urlopen(urllib.request.Request(url, headers=UA), timeout=30))
    for page in (d.get("query") or {}).get("pages", {}).values():
        ii = (page.get("imageinfo") or [{}])[0]
        w, h = ii.get("width", 0), ii.get("height", 0)
        if w < 2400 or h < 1300 or not (1.3 < w / h < 2.2): continue
        m = ii.get("extmetadata", {})
        lic = m.get("LicenseShortName", {}).get("value", "")
        if not lic.lower().startswith(OK) and "public domain" not in lic.lower(): continue
        artist = re.sub("<[^>]+>", "", m.get("Artist", {}).get("value", "")).strip()
        print(json.dumps({"title": page["title"], "w": w, "h": h, "thumb": ii.get("thumburl"), "page": ii.get("descriptionurl"),
                          "license": lic, "artist": artist[:80]}))

search(sys.argv[1], int(sys.argv[2]) if len(sys.argv) > 2 else 40)
