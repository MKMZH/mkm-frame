import subprocess, sys, json
for fn in sys.argv[1:]:
    for idx in ("a:0","a:1"):
        r = subprocess.run(["ffprobe","-v","error","-select_streams",idx,"-show_entries","packet=pts_time,size,data","-show_data","-of","json",fn],capture_output=True,text=True)
        pk = json.loads(r.stdout or '{}').get("packets",[])
        if not pk: continue
        hits=[]
        for i,p in enumerate(pk):
            line = [l for l in p["data"].split("\n") if l.strip()][0]
            hexs = line.split(":",1)[1].strip()[:39].replace(" ","")
            if int(hexs[:2],16)>>5 == 5: hits.append((i,p["pts_time"],p["size"],hexs[:30]))
        print(fn, idx, "packets", len(pk), "PCE packets:", len(hits), hits[:2], hits[-1:] if hits else "")
