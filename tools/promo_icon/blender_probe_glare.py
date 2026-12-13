"""探测 CompositorNodeGlare 在 Blender 5.2 的属性与输入口。"""

import bpy

ng = bpy.data.node_groups.new("ProbeComp", "CompositorNodeTree")
glare = ng.nodes.new("CompositorNodeGlare")

props = [p.identifier for p in glare.bl_rna.properties if not p.is_readonly]
inputs = []
for sock in glare.inputs:
    entry = {"name": sock.name, "type": sock.type}
    if sock.type == "MENU":
        try:
            entry["items"] = [i.identifier for i in sock.bl_rna.properties["default_value"].enum_items]
        except Exception:
            pass
    inputs.append(entry)

result = {
    "props": props,
    "inputs": inputs,
    "outputs": [s.name for s in glare.outputs],
}
