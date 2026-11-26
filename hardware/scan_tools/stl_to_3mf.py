"""Pack a binary STL into a plain 3MF (one object, millimetres), the same layout as the earlier export.
Run: python3 stl_to_3mf.py <in.stl> <out.3mf> <title>"""
import struct, sys, zipfile
import numpy as np

raw = open(sys.argv[1], "rb").read()
n = struct.unpack("<I", raw[80:84])[0]
rec = np.frombuffer(raw, dtype=np.dtype([("n", "<f4", 3), ("v", "<f4", (3, 3)), ("a", "<u2")]), count=n, offset=84)
v = rec["v"].reshape(-1, 3)
uniq, inv = np.unique(v, axis=0, return_inverse=True)
tri = inv.reshape(-1, 3)
tri = tri[(tri[:, 0] != tri[:, 1]) & (tri[:, 1] != tri[:, 2]) & (tri[:, 0] != tri[:, 2])]
title = sys.argv[3]
parts = ['<?xml version="1.0" encoding="UTF-8"?>\n<model unit="millimeter" xml:lang="en-US" xmlns="http://schemas.microsoft.com/3dmanufacturing/core/2015/02">\n',
         f'<metadata name="Title">{title}</metadata>\n<resources><object id="1" type="model" name="{title}"><mesh><vertices>\n']
parts.append("".join(f'<vertex x="{x:.6g}" y="{y:.6g}" z="{z:.6g}"/>\n' for x, y, z in uniq))
parts.append("</vertices><triangles>\n")
parts.append("".join(f'<triangle v1="{a}" v2="{b}" v3="{c}"/>\n' for a, b, c in tri))
parts.append('</triangles></mesh></object></resources>\n<build><item objectid="1"/></build>\n</model>\n')
with zipfile.ZipFile(sys.argv[2], "w", zipfile.ZIP_DEFLATED) as z:
    z.writestr("[Content_Types].xml", '<?xml version="1.0" encoding="UTF-8"?><Types xmlns="http://schemas.openxmlformats.org/package/2006/content-types"><Default Extension="rels" ContentType="application/vnd.openxmlformats-package.relationships+xml"/><Default Extension="model" ContentType="application/vnd.ms-package.3dmanufacturing-3dmodel+xml"/></Types>')
    z.writestr("_rels/.rels", '<?xml version="1.0" encoding="UTF-8"?><Relationships xmlns="http://schemas.openxmlformats.org/package/2006/relationships"><Relationship Target="/3D/3dmodel.model" Id="rel0" Type="http://schemas.microsoft.com/3dmanufacturing/2013/01/3dmodel"/></Relationships>')
    z.writestr("3D/3dmodel.model", "".join(parts))
# every edge must be shared by exactly two triangles, in opposite directions (closed, consistently wound)
e = np.vstack([tri[:, [0, 1]], tri[:, [1, 2]], tri[:, [2, 0]]])
key = e[:, 0].astype(np.int64) * len(uniq) + e[:, 1]
rev = e[:, 1].astype(np.int64) * len(uniq) + e[:, 0]
ok = len(np.unique(key)) == len(key) and np.array_equal(np.sort(key), np.sort(rev))
vol = float(np.einsum("ij,ij->i", uniq[tri[:, 0]].astype(float), np.cross(uniq[tri[:, 1]].astype(float), uniq[tri[:, 2]].astype(float))).sum() / 6)
print(f"{len(uniq)} vertices, {len(tri)} triangles, closed and consistently wound: {ok}, volume {vol:.1f} mm3, "
      f"bounds {uniq.min(axis=0).round(2).tolist()} .. {uniq.max(axis=0).round(2).tolist()}")
