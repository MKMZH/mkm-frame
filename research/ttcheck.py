"""Read what TikTok actually serves for a public post (all quality gears)."""
import json, re, sys, urllib.request, http.cookiejar

UA = ("Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 "
      "(KHTML, like Gecko) Chrome/131.0 Safari/537.36")


def fetch(url):
    jar = http.cookiejar.CookieJar()
    op = urllib.request.build_opener(urllib.request.HTTPCookieProcessor(jar))
    op.addheaders = [("User-Agent", UA), ("Accept-Language", "en-US,en;q=0.9")]
    r = op.open(url, timeout=25)
    return op, r.geturl(), r.read().decode("utf-8", "replace")


def streams(url):
    op, final, html = fetch(url)
    m = re.search(r'<script id="__UNIVERSAL_DATA_FOR_REHYDRATION__"[^>]*>(.*?)</script>', html, re.S)
    if not m:
        return op, final, None
    d = json.loads(m.group(1))
    item = d["__DEFAULT_SCOPE__"].get("webapp.video-detail", {}).get("itemInfo", {}).get("itemStruct", {})
    return op, final, item


if __name__ == "__main__":
    op, final, item = streams(sys.argv[1])
    if not item:
        print("no data", final); sys.exit(1)
    v = item["video"]
    print("final:", final)
    print("declared:", v.get("width"), "x", v.get("height"), "dur", v.get("duration"),
          "definition", v.get("definition"), "VQScore", v.get("VQScore"))
    for b in v.get("bitrateInfo") or []:
        pa = b.get("PlayAddr") or {}
        print(f"  {b.get('GearName'):<28} {pa.get('Width')}x{pa.get('Height')} "
              f"fps={b.get('BitrateFPS')} codec={b.get('CodecType')} "
              f"{(b.get('Bitrate') or 0)/1e6:.2f}Mbps size={pa.get('DataSize')}")
    if "--keys" in sys.argv:
        print(json.dumps({k: v[k] for k in v if k not in ("bitrateInfo",)}, indent=1)[:3000])
