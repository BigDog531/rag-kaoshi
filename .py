import pathlib, re
t = pathlib.Path(r"D:\IT\08_Trae_Workplace\projects\kaoyan-rag-qa\docs\AI协作与提示词存档.md").read_text(encoding="utf-8")
for kw in ["IPv4", "142", "145", "模板", "12-28 22:07", "21:49", "13:53", "14:01", "16:51", "20:05"]:
    hits = [l for l in t.splitlines() if kw in l]
    print(f"--- {kw} ({len(hits)}) ---")
    for h in hits[:4]:
        print(" ", h[:220])
