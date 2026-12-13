"""渲染「真实 5 秒色相周期」的 5 帧单色样张（t = 0/1/2/3/4 秒）。

这是算法原样的时间维证据：每帧全剑单一纯 hue，等于 ColorResolver.resolveRainbowColor
在不同 millis 下的输出。渲染完恢复渐变色相链路。
"""

import colorsys

import bpy

OUT_DIR = "C:/Users/97128/Documents/GitHub/Enchanted Outlines/tools/promo_icon"
scene = bpy.data.scenes["PromoIcon_RPGRainbow"]
mat = bpy.data.materials["RPG_Rainbow_Outline"]
tree = mat.node_tree
hsv = next(n for n in tree.nodes if n.type == "HUE_SAT")

# 记下渐变色相连线，便于渲染后还原
hue_links = [(l.from_socket, l.to_socket) for l in tree.links if l.to_socket == hsv.inputs["Hue"]]
for l in [l for l in tree.links if l.to_socket == hsv.inputs["Hue"]]:
    tree.links.remove(l)

H0 = 0.6522
scene.render.resolution_x = 512
scene.render.resolution_y = 512
scene.cycles.samples = 64

# 证据图必须让颜色等于算法原始输出：
#   emission 强度 1.0（避免通道裁剪）+ 直接喂「Java sRGB 值线性化后」的常量色
emit = next(n for n in tree.nodes if n.type == "EMISSION")
saved_strength = emit.inputs["Strength"].default_value
emit.inputs["Strength"].default_value = 1.0


def srgb_to_linear(c):
    return c / 12.92 if c <= 0.04045 else ((c + 0.055) / 1.055) ** 2.4


# 证据帧要纯净：旁路合成器的 Glare（泛光会抬高亮度、改变采样值）
glare_node = None
ng = scene.compositing_node_group
if ng:
    for node in ng.nodes:
        if node.bl_idname == "CompositorNodeGlare":
            glare_node = node
            node.mute = True

shots = []
saved_emit = list(emit.inputs["Color"].default_value)
for l in [l for l in tree.links if l.to_socket == emit.inputs["Color"]]:
    tree.links.remove(l)

for k in range(5):
    hue = (H0 + k / 5.0) % 1.0
    java_rgb = colorsys.hsv_to_rgb(hue, 1.0, 1.0)
    lin = [srgb_to_linear(v) for v in java_rgb]
    emit.inputs["Color"].default_value = (lin[0], lin[1], lin[2], 1.0)
    path = "%s/cycle_t%ds.png" % (OUT_DIR, k)
    scene.render.filepath = path
    bpy.ops.render.render(write_still=True)
    shots.append({"t_ms": k * 1000, "hue": round(hue, 4),
                  "java_rgb": [round(v * 255) for v in java_rgb], "file": path})

if glare_node is not None:
    glare_node.mute = False
# 还原强度、发射色与渐变色相链路
emit.inputs["Strength"].default_value = saved_strength
emit.inputs["Color"].default_value = saved_emit
tree.links.new(hsv.outputs["Color"], emit.inputs["Color"]) if False else None
for from_sock, to_sock in hue_links:
    tree.links.new(from_sock, to_sock)

result = {"frames": shots}
