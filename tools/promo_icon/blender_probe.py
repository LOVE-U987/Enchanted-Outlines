"""探测 Blender 5.2 的合成器 / 节点 API 形态，避免猜。"""

import bpy

scene = bpy.data.scenes["PromoIcon_RPGRainbow"]
probe = {
    "has_use_nodes": hasattr(scene, "use_nodes"),
    "has_node_tree": hasattr(scene, "node_tree"),
    "has_compositing_node_group": hasattr(scene, "compositing_node_group"),
    "compositing_attrs": [a for a in dir(scene) if "node" in a.lower() or "compos" in a.lower()],
    "view_transforms": [i.identifier for i in scene.view_settings.bl_rna.properties["view_transform"].enum_items],
    "engines": [i.identifier for i in bpy.types.RenderSettings.bl_rna.properties["engine"].enum_items],
}

# 试建合成节点，捕获真实错误
err = None
try:
    scene.use_nodes = True
    tree = scene.node_tree
    tree.nodes.clear()
    glare = tree.nodes.new("CompositorNodeGlare")
    probe["glare_created"] = True
    probe["glare_types"] = [i.identifier for i in glare.bl_rna.properties["glare_type"].enum_items]
except Exception as exc:  # noqa: BLE001
    err = repr(exc)
    probe["glare_created"] = False

probe["error"] = err
result = probe
