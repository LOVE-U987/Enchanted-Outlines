"""隔离：只渲本体（隐藏 4 个描边拷贝），检查图腾区域是否出现青色片。"""

import bpy

OUT_DIR = "C:/Users/97128/Documents/GitHub/Enchanted Outlines/tools/promo_icon"
scene = bpy.data.scenes["PromoIcon_RPGRainbow"]
scene.render.resolution_x = 1024
scene.render.resolution_y = 1024
scene.cycles.samples = 48

rings = [bpy.data.objects["Outline_diag_%d" % i] for i in range(4)]
for r in rings:
    r.hide_render = True
scene.render.filepath = OUT_DIR + "/iso_body_only.png"
bpy.ops.render.render(write_still=True)
for r in rings:
    r.hide_render = False

# 本体材质的贴图采样设置
mat = bpy.data.materials["DiamondSword_Mat"]
tex = next((n for n in mat.node_tree.nodes if n.type == "TEX_IMAGE"), None)
result = {
    "rendered": OUT_DIR + "/iso_body_only.png",
    "tex_interp": tex.interpolation if tex else None,
    "tex_ext": tex.extension if tex else None,
    "bevel": [(m.name, m.width, m.segments) for m in bpy.data.objects["DiamondSword_Body"].modifiers],
}
