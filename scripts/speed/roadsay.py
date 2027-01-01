import json,statistics,sys
d=json.load(open(sys.argv[1])); print(d["ceiling"])
keys=sys.argv[2].split(",") if len(sys.argv)>2 else ["opens","open_cpu","call_ms","call_lost","far_page_ms","far_mbit","many_gbit","page_ms"]
for line,table in d["lines"].items():
    print("==",line)
    for name,e in table.items():
        print("  %-10s"%name," ".join("%s %s"%(k,"/".join("%.4g"%t[k] for t in e["tries"] if k in t) or "-") for k in keys), e["error"] or "")
