"""诊断材质：打印描边对象所用材质、节点、输入值与连线。"""

import bpy

res = {"objects": [], "materials": {}}

for name in ("DiamondSword_Body", "Outline_diag_0"):
    ob = bpy.data.objects.get(name)
    if ob is None:
        continue
    res["objects"].append({
        "name": name,
        "materials": [m.name if m else None for m in ob.data.materials],
        "poly_count": len(ob.data.polygons),
    })

mat = bpy.data.materials.get("RPG_Rainbow_Outline")
if mat and mat.use_nodes:
    tree = mat.node_tree
    info = {"nodes": [], "links": []}
    for node in tree.nodes:
        entry = {"type": node.type, "name": node.name}
        ins = {}
        for sock in node.inputs:
            if hasattr(sock, "default_value"):
                try:
                    val = sock.default_value
                    if hasattr(val, "__len__"):
                        val = [round(float(v), 4) for v in val]
                    else:
                        val = round(float(val), 4)
                    ins[sock.name] = {"value": val, "linked": bool(sock.is_linked)}
                except Exception:
                    ins[sock.name] = {"linked": bool(sock.is_linked)}
            else:
                ins[sock.name] = {"linked": bool(sock.is_linked)}
        entry["inputs"] = ins
        info["nodes"].append(entry)
    for link in tree.links:
        info["links"].append("%s.%s -> %s.%s" % (
            link.from_node.name, link.from_socket.name, link.to_node.name, link.to_socket.name))
    res["materials"]["RPG_Rainbow_Outline"] = info

res["all_materials"] = [m.name for m in bpy.data.materials]
result = res
