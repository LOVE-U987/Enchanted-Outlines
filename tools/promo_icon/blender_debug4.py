"""列出当前场景所有对象：材质、hide_render、包围盒，找出白色几何的真身。"""

import bpy
from mathutils import Vector

scene = bpy.data.scenes["PromoIcon_RPGRainbow"]
rows = []
for ob in scene.collection.all_objects:
    mats = [m.name if m else None for m in ob.data.materials] if ob.type == "MESH" else []
    bb = [ob.matrix_world @ Vector(c) for c in ob.bound_box] if ob.type == "MESH" else []
    rows.append({
        "name": ob.name,
        "type": ob.type,
        "mats": mats,
        "hide_render": ob.hide_render,
        "polys": len(ob.data.polygons) if ob.type == "MESH" else None,
        "z": [round(min(v.z for v in bb), 4), round(max(v.z for v in bb), 4)] if bb else None,
        "loc": [round(v, 4) for v in ob.location],
    })

result = {
    "scene_objects": rows,
    "all_scenes": [s.name for s in bpy.data.scenes],
    "all_mesh_objects": [o.name for o in bpy.data.objects if o.type == "MESH"],
    "materials_detail": {
        m.name: {
            "use_nodes": m.use_nodes,
            "node_types": [n.type for n in m.node_tree.nodes] if m.use_nodes and m.node_tree else [],
        }
        for m in bpy.data.materials
    },
}
