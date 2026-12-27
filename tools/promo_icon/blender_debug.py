"""诊断：正视 / 侧视两张参考图 + 相机与描边物体位置打印。

目的：把「几何 = 贴图 alpha」「描边 = 4 对角拷贝」这两件事与相机角度解耦，
先确认几何正确，再调构图。
"""

import math

import bpy
from mathutils import Vector

OUT_DIR = "C:/Users/97128/Documents/GitHub/Enchanted Outlines/tools/promo_icon"
scene = bpy.data.scenes["PromoIcon_RPGRainbow"]
res = []

# 修色相基底：HueSaturation 旋转白色恒为白色，必须喂纯红
ring_mat = bpy.data.materials["RPG_Rainbow_Outline"]
hsv = next(n for n in ring_mat.node_tree.nodes if n.type == "HUE_SAT")
hsv.inputs["Color"].default_value = (1.0, 0.0, 0.0, 1.0)
res.append({"hsv_base": list(hsv.inputs["Color"].default_value)})

cam = bpy.data.objects["IconCam"]
res.append({"cam_loc": list(cam.location), "cam_rot_deg": [round(math.degrees(a), 2) for a in cam.rotation_euler],
            "ortho_scale": cam.data.ortho_scale})

for name in ("DiamondSword_Body", "Outline_diag_0", "Outline_diag_1", "Outline_diag_2", "Outline_diag_3"):
    ob = bpy.data.objects.get(name)
    if ob:
        bb = [ob.matrix_world @ Vector(c) for c in ob.bound_box]
        xs = [v.x for v in bb]
        ys = [v.y for v in bb]
        zs = [v.z for v in bb]
        res.append({
            "obj": name,
            "loc": [round(v, 4) for v in ob.location],
            "x": [round(min(xs), 4), round(max(xs), 4)],
            "y": [round(min(ys), 4), round(max(ys), 4)],
            "z": [round(min(zs), 4), round(max(zs), 4)],
        })

scene.render.resolution_x = 512
scene.render.resolution_y = 512
scene.cycles.samples = 32
cam.data.type = "ORTHO"
cam.data.ortho_scale = 1.3


def shoot(name, loc, rot_deg):
    cam.location = loc
    cam.rotation_euler = [math.radians(a) for a in rot_deg]
    scene.render.filepath = OUT_DIR + "/" + name + ".png"
    bpy.ops.render.render(write_still=True)
    return name


# 正对 +Z（相机在 +Z，看向 -Z）
shoot("diag_front", (0.0, 0.0, 3.0), (0.0, 0.0, 0.0))
# 3/4 视角参考
shoot("diag_three_quarter", (1.0, -2.6, 0.9), (75.0, 0.0, 21.0))

result = {"info": res, "rendered": ["diag_front.png", "diag_three_quarter.png"]}
