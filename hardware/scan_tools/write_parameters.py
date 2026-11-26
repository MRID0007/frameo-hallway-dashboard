"""Write frame_backplate.parameters.json (flat name -> value, exactly what cad_run reads back as saved values when
it is given script_path) and frame_backplate.parameters.sources.json (value + where each number came from) from the
P block of frame_backplate.py.  Run: python3 write_parameters.py <frame_backplate.py> <out.parameters.json> <out.sources.json>"""
import ast, json, re, sys

src = open(sys.argv[1]).read()
tree = ast.parse(src)
P = UNMEASURED = None
for node in tree.body:
    if isinstance(node, ast.Assign) and len(node.targets) == 1 and isinstance(node.targets[0], ast.Name):
        if node.targets[0].id == "P":
            P = ast.literal_eval(node.value)
        if node.targets[0].id == "UNMEASURED":
            UNMEASURED = ast.literal_eval(node.value)
assert P and UNMEASURED is not None
flat = {k: (int(v) if isinstance(v, float) and v == int(v) else v) for k, v in P.items()}
json.dump(flat, open(sys.argv[2], "w"), indent=2)
open(sys.argv[2], "a").write("\n")

sources = {}
for k in P:
    m = re.search(r'^\s*"%s":\s*[^#\n]*#\s*(.*)$' % re.escape(k), src, re.M)
    note = m.group(1).strip() if m else ""
    if "scan 2026-11-25" in note:
        origin = "scan 2026-11-25"
    elif k in UNMEASURED or "unmeasured (placeholder" in note:
        origin = "unmeasured (placeholder)"
    else:
        origin = "design choice"
    sources[k] = {"value": flat[k], "source": origin, "note": note}
bad = [k for k in UNMEASURED if sources[k]["source"] != "unmeasured (placeholder)"]
assert not bad, bad
json.dump({"_about": "Where each value in frame_backplate.parameters.json comes from. That file has to stay a flat "
                     "name -> value map (cad_run reads it back), so the per-parameter comments live here and in the P block of frame_backplate.py.",
           "parameters": sources}, open(sys.argv[3], "w"), indent=2)
open(sys.argv[3], "a").write("\n")
n = {}
for v in sources.values():
    n[v["source"]] = n.get(v["source"], 0) + 1
print(n)
