"""隔离实验：分别渲 A 仅描边、B 描边纯红直连、C 关闭色相 Fac。

用像素采样判断白色到底来自哪里。
"""

import bpy

OUT_DIR = "C:/Users/97128/Documents/GitHub/Enchanted Outlines/tools/promo_icon"

scene = bpy.data.scenes["PromoIcon_RPGRainbow"]
cam = bpy.data.objects["IconCam"]
cam.location = (0.0, 0.0, 3.0)
cam.rotation_euler = (0.0, 0.0, 0.0)
scene.render.resolution_x = 256
scene.render.resolution_y = 256
scene.cycles.samples = 16
scene.render.filepath = OUT_DIR + "/iso.png"

body = bpy.data.objects["DiamondSword_Body"]
mat = bpy.data.materials["RPG_Rainbow_Outline"]
tree = mat.node_tree
hsv = next(n for n in tree.nodes if n.type == "HUE_SAT")
emit = next(n for n in tree.nodes if n.type == "EMISSION")

shots = []

# A: 仅描边，保持当前链路
body.hide_render = True
scene.render.filepath = OUT_DIR + "/iso_a_ringonly.png"
bpy.ops.render.render(write_still=True)
shots.append("iso_a_ringonly.png")

# B: 断开色相链，纯红直连
hue_link = [l for l in tree.links if l.to_socket == hsv.inputs["Hue"]]
for l in list(hue_link):
    tree.links.remove(l)
for l in [l for l in tree.links if l.to_socket == emit.inputs["Color"]]:
    tree.links.remove(l)
emit.inputs["Color"].default_value = (1.0, 0.0, 0.0, 1.0)
scene.render.filepath = OUT_DIR + "/iso_b_red.png"
bpy.ops.render.render(write_still=True)
shots.append("iso_b_red.png")

# C: 恢复色相链，Hue 固定 0.5（无偏移，应为基底红）
tree.links.new(emit.inputs["Color"].default_value and hsv.outputs["Color"] or hsv.outputs["Color"], emit.inputs["Color"])
hsv.inputs["Hue"].default_value = 0.5
scene.render.filepath = OUT_DIR + "/iso_c_hue05.png"
bpy.ops.render.render(write_still=True)
shots.append("iso_c_hue05.png")

body.hide_render = False
result = {"shots": shots}
