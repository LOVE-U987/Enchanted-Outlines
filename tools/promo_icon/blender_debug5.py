"""隔离：只渲描边（隐藏本体），检查图腾区域是否出现青色片。

同时打印本体面数与 UV 抽样，排查 UV 索引错位。
"""

import bpy

OUT_DIR = "C:/Users/97128/Documents/GitHub/Enchanted Outlines/tools/promo_icon"
scene = bpy.data.scenes["PromoIcon_RPGRainbow"]
scene.render.resolution_x = 1024
scene.render.resolution_y = 1024
scene.cycles.samples = 48

body = bpy.data.objects["DiamondSword_Body"]
body.hide_render = True
scene.render.filepath = OUT_DIR + "/iso_ring_only.png"
bpy.ops.render.render(write_still=True)
body.hide_render = False

# UV 抽样：取本体若干面，看 UV 中心是否落在贴图青色区域（blade 在右上）
me = body.data
uv = me.uv_layers.active.data
samples = []
for i, poly in enumerate(me.polygons):
    if i % 40 != 0:
        continue
    us = [uv[poly.loop_start + k].uv for k in range(poly.loop_total)]
    cu = sum(u[0] for u in us) / len(us)
    cv = sum(u[1] for u in us) / len(us)
    zs = [me.vertices[v].co.z for v in poly.vertices]
    ys = [me.vertices[v].co.y for v in poly.vertices]
    samples.append({
        "face": i,
        "uv": [round(cu, 3), round(cv, 3)],
        "local_y": round(sum(ys) / len(ys), 3),
        "normal_z_like": round(sum(zs) / len(zs), 3),
    })

result = {"face_count": len(me.polygons), "uv_samples": samples[:12],
          "rendered": OUT_DIR + "/iso_ring_only.png"}
