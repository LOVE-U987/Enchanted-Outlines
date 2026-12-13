"""RPG 虹灯（Enchanted Outlines 内置轮廓包）宣发图标 —— 场景构建 v2。

算法来源（仓库源码，不臆造）：
  ColorResolver.resolveRainbowColor：
      hue = (millis % 5000 + itemId.hashCode()) / 5000f
      rgb = HSBtoRGB(hue, 1.0f, 1.0f)                       # S=1, B=1 全饱和
  OutlineRenderer：
      t = thickness * THICKNESS_SCALE(0.5) / 16             # 模型单位
      DIAG_OFFSETS = {(1,1),(1,-1),(-1,1),(-1,-1)}          # 4 对角拷贝

v2 修的东西：
  - 重跑前按名字前缀彻底清除对象/网格/材质/场景（v1 只删孤儿数据 → 出现 .001 副本，
    改动打在原件上，渲染用的却是副本）；
  - Hue/Saturation 的基底色必须是纯红（旋转白色恒白）；
  - Blender 5.x 合成器是 scene.compositing_node_group，不是 scene.node_tree；
  - 贴图物品不能俯拍：相机接近正对 + 轻微俯角，斜向构图靠平面内旋转。

通过 Blender 官方 MCP 插件的 bridge 执行；结果写入 result。
"""

import math

import bpy
from mathutils import Vector

# ---------------------------------------------------------------- 参数
OUT_DIR = "C:/Users/97128/Documents/GitHub/Enchanted Outlines/tools/promo_icon"
TEX_PATH = OUT_DIR + "/diamond_sword.png"
ITEM_ID = "minecraft:diamond_sword"

THICKNESS = 1.0         # 名义像素（mod 默认 1.0 → 实际偏移 0.5 像素）
THICKNESS_SCALE = 0.5   # OutlineRenderer.THICKNESS_SCALE
BODY_DEPTH_PX = 1.2     # 剑身厚度（像素），仅立体感
MODE = "gradient"
RES = 2048
SAMPLES = 160
EMIT_STRENGTH = 2.6
ROOT_ROT_Z_DEG = 10.0   # 平面内旋转：斜向构图
CAM_AZIMUTH_DEG = 24.0
CAM_ELEVATION_DEG = -13.0
ORTHO_SCALE = 1.42
SAVE_BLEND = True

PREFIXES = (
    "PromoIcon", "DiamondSword", "Outline_diag", "RPG_Rainbow",
    "IconCam", "SwordRoot", "Key", "Fill", "Rim",
)


def java_hash(text):
    """Java String.hashCode（int32 溢出）。"""
    h = 0
    for ch in text:
        h = (h * 31 + ord(ch)) & 0xFFFFFFFF
    if h >= (1 << 31):
        h -= 1 << 32
    return h


HASH = java_hash(ITEM_ID)
H0 = (HASH % 5000) / 5000.0   # t=0 的起始色相（0.6522 → 蓝紫）

# ---------------------------------------------------------------- 清理旧数据
for _ob in list(bpy.data.objects):
    if _ob.name.startswith(PREFIXES):
        bpy.data.objects.remove(_ob, do_unlink=True)
for _sc in list(bpy.data.scenes):
    if _sc.name.startswith(PREFIXES):
        bpy.data.scenes.remove(_sc)
for _coll in (bpy.data.meshes, bpy.data.materials, bpy.data.cameras,
              bpy.data.lights, bpy.data.node_groups):
    for _idb in list(_coll):
        if _idb.name.startswith(PREFIXES):
            try:
                _coll.remove(_idb)
            except Exception:
                pass

# ---------------------------------------------------------------- 贴图 alpha
img = bpy.data.images.load(TEX_PATH, check_existing=True)
W, H = img.size
px = list(img.pixels)
mask = {}
for yy in range(H):
    for xx in range(W):
        if px[(yy * W + xx) * 4 + 3] > 0.5:
            mask[(xx, yy)] = True
cells = set(mask.keys())

# ---------------------------------------------------------------- 场景
scene = bpy.data.scenes.new("PromoIcon_RPGRainbow")
try:
    bpy.context.window.scene = scene
except Exception:
    pass
scene.render.engine = "CYCLES"
scene.cycles.device = "CPU"
scene.cycles.samples = SAMPLES
scene.cycles.use_denoising = True
scene.render.resolution_x = RES
scene.render.resolution_y = RES
scene.render.resolution_percentage = 100
scene.render.film_transparent = True
scene.render.image_settings.file_format = "PNG"
scene.render.image_settings.color_mode = "RGBA"
view_tf = None
for _tf in ("Standard", "sRGB", "None", "AgX"):
    try:
        scene.view_settings.view_transform = _tf
        view_tf = _tf
        break
    except Exception:
        continue
try:
    scene.view_settings.look = "None"
except Exception:
    pass

world = bpy.data.worlds.new("PromoIconWorld")
world.use_nodes = True
wbg = world.node_tree.nodes["Background"]
wbg.inputs["Color"].default_value = (0.010, 0.010, 0.014, 1.0)
wbg.inputs["Strength"].default_value = 1.0
scene.world = world

S = 1.0 / 16.0


def make_mesh(name, verts, faces, face_uvs):
    me = bpy.data.meshes.new(name)
    me.from_pydata(verts, [], faces)
    me.update()
    uv = me.uv_layers.new(name="UVMap")
    for f_idx, poly in enumerate(me.polygons):
        for k in range(poly.loop_total):
            uv.data[poly.loop_start + k].uv = face_uvs[f_idx][k]
    me.validate()
    obj = bpy.data.objects.new(name, me)
    scene.collection.objects.link(obj)
    return obj


def pixel_rect(x, y):
    u0 = x / 16.0
    v0 = y / 16.0
    return [(u0, v0), (u0 + 1 / 16.0, v0), (u0 + 1 / 16.0, v0 + 1 / 16.0), (u0, v0 + 1 / 16.0)]


def build_shape(name, z_center, depth_units, shape_cells):
    verts = []
    faces = []
    face_uvs = []
    index = {}

    def vid(px_, py_, pz_):
        key = (round(px_, 6), round(py_, 6), round(pz_, 6))
        if key not in index:
            index[key] = len(verts)
            verts.append(key)
        return index[key]

    hd = depth_units / 2.0
    for (x, y) in shape_cells:
        x0 = (x - 8) * S
        x1 = x0 + S
        y0 = (y - 8) * S
        y1 = y0 + S
        zf = z_center + hd
        zb = z_center - hd
        uvs = pixel_rect(x, y)
        faces.append([vid(x0, y0, zf), vid(x1, y0, zf), vid(x1, y1, zf), vid(x0, y1, zf)])
        face_uvs.append(uvs)
        faces.append([vid(x0, y0, zb), vid(x0, y1, zb), vid(x1, y1, zb), vid(x1, y0, zb)])
        face_uvs.append(uvs)
        if (x + 1, y) not in shape_cells:
            faces.append([vid(x1, y0, zb), vid(x1, y0, zf), vid(x1, y1, zf), vid(x1, y1, zb)])
            face_uvs.append(uvs)
        if (x - 1, y) not in shape_cells:
            faces.append([vid(x0, y0, zb), vid(x0, y0, zf), vid(x0, y1, zf), vid(x0, y1, zb)])
            face_uvs.append(uvs)
        if (x, y + 1) not in shape_cells:
            faces.append([vid(x0, y1, zb), vid(x0, y1, zf), vid(x1, y1, zf), vid(x1, y1, zb)])
            face_uvs.append(uvs)
        if (x, y - 1) not in shape_cells:
            faces.append([vid(x0, y0, zb), vid(x0, y0, zf), vid(x1, y0, zf), vid(x1, y0, zb)])
            face_uvs.append(uvs)
    return make_mesh(name, verts, faces, face_uvs)


# 根空物体：平面内旋转做斜向构图（不影响贴图/描边的局部坐标语义）
root = bpy.data.objects.new("SwordRoot", None)
scene.collection.objects.link(root)
root.rotation_euler = (0.0, 0.0, math.radians(ROOT_ROT_Z_DEG))

body = build_shape("DiamondSword_Body", 0.0, BODY_DEPTH_PX * S, cells)
body.parent = root

bevel = body.modifiers.new("Bevel", "BEVEL")
bevel.width = 0.0035
bevel.segments = 2
bevel.limit_method = "ANGLE"
bevel.angle_limit = math.radians(30)

# ---------------------------------------------------------------- 本体材质
body_mat = bpy.data.materials.new("DiamondSword_Mat")
body_mat.use_nodes = True
nt = body_mat.node_tree
bsdf = nt.nodes["Principled BSDF"]
tex = nt.nodes.new("ShaderNodeTexImage")
tex.image = img
tex.interpolation = "Closest"
tex.extension = "EXTEND"
nt.links.new(tex.outputs["Color"], bsdf.inputs["Base Color"])
bsdf.inputs["Metallic"].default_value = 0.08
bsdf.inputs["Roughness"].default_value = 0.45
body.data.materials.append(body_mat)

# ---------------------------------------------------------------- 描边：4 对角拷贝
ring_t = THICKNESS * THICKNESS_SCALE * S
gap = 0.0008
z_ring = BODY_DEPTH_PX * S / 2.0 - gap   # 贴正面轮廓之后：与本体正面轮廓共边
ring_objs = []
for i, (ox, oy) in enumerate(((1, 1), (1, -1), (-1, 1), (-1, -1))):
    ring = build_shape("Outline_diag_%d" % i, z_ring, 0.0008, cells)
    ring.location.x += ox * ring_t
    ring.location.y += oy * ring_t
    ring.parent = root
    ring_objs.append(ring)


def rainbow_material(name, mode, h0):
    mat = bpy.data.materials.new(name)
    mat.use_nodes = True
    tree = mat.node_tree
    tree.nodes.clear()
    out = tree.nodes.new("ShaderNodeOutputMaterial")
    out.location = (700, 0)
    emit = tree.nodes.new("ShaderNodeEmission")
    emit.location = (460, 0)
    emit.inputs["Strength"].default_value = EMIT_STRENGTH
    hsv = tree.nodes.new("ShaderNodeHueSaturation")
    hsv.location = (240, 0)
    hsv.inputs["Color"].default_value = (1.0, 0.0, 0.0, 1.0)   # 基底纯红：旋转白色恒白
    hsv.inputs["Saturation"].default_value = 1.0                # HSBtoRGB: S=1
    hsv.inputs["Value"].default_value = 1.0                     # HSBtoRGB: B=1
    # Java HSBtoRGB 返回 sRGB 编码值；Blender 的材质颜色是线性空间，
    # 直接喂会再编码一次（实测 22→89）。Gamma(0.4545) 即 c^2.2 近似线性化。
    gamma = tree.nodes.new("ShaderNodeGamma")
    gamma.location = (350, -160)
    gamma.inputs["Gamma"].default_value = 0.4545
    tree.links.new(hsv.outputs["Color"], gamma.inputs["Color"])
    tree.links.new(gamma.outputs["Color"], emit.inputs["Color"])
    tree.links.new(emit.outputs["Emission"], out.inputs["Surface"])

    anim_node = None
    if mode == "gradient":
        tc = tree.nodes.new("ShaderNodeTexCoord")
        tc.location = (-620, 0)
        # 关键：4 个对角拷贝必须共用同一坐标场（根空物体），否则各自被平移
        # ±0.5px → 渐变相位错开，叠压处出现彩色细边
        tc.object = bpy.data.objects.get("SwordRoot")
        sep = tree.nodes.new("ShaderNodeSeparateXYZ")
        sep.location = (-440, 0)
        tree.links.new(tc.outputs["Object"], sep.inputs["Vector"])
        mr = tree.nodes.new("ShaderNodeMapRange")
        mr.location = (-260, 0)
        mr.inputs["From Min"].default_value = -0.5
        mr.inputs["From Max"].default_value = 0.5
        mr.inputs["To Min"].default_value = 0.0
        mr.inputs["To Max"].default_value = 1.0
        tree.links.new(sep.outputs["Y"], mr.inputs["Value"])
        add = tree.nodes.new("ShaderNodeMath")
        add.operation = "ADD"
        add.location = (-80, 0)
        add.inputs[1].default_value = h0
        tree.links.new(mr.outputs["Result"], add.inputs[0])
        fract = tree.nodes.new("ShaderNodeMath")
        fract.operation = "FRACT"
        fract.location = (40, 0)
        tree.links.new(add.outputs[0], fract.inputs[0])
        shift = tree.nodes.new("ShaderNodeMath")
        shift.operation = "ADD"
        shift.location = (130, -140)
        shift.inputs[1].default_value = 0.5      # HueSaturation 0.5 = 不偏移
        tree.links.new(fract.outputs[0], shift.inputs[0])
        tree.links.new(shift.outputs[0], hsv.inputs["Hue"])
        anim_node = add
    else:
        hsv.inputs["Hue"].default_value = (h0 + 0.5) % 1.0
    return mat, anim_node


ring_mat, anim_node = rainbow_material("RPG_Rainbow_Outline", MODE, H0)
for ring in ring_objs:
    ring.data.materials.append(ring_mat)

# 真实时间轴：5 秒 = 150 帧 @30fps 走满一圈色相（在 .blend 里可直接拖时间轴看）
scene.frame_start = 1
scene.frame_end = 150
scene.render.fps = 30
if anim_node is not None:
    sock = anim_node.inputs[1]
    sock.default_value = H0
    sock.keyframe_insert("default_value", frame=1)
    sock.default_value = H0 + 1.0
    sock.keyframe_insert("default_value", frame=151)

# ---------------------------------------------------------------- 相机 / 灯光
cam_data = bpy.data.cameras.new("IconCam")
cam_data.type = "ORTHO"
cam_data.ortho_scale = ORTHO_SCALE
cam = bpy.data.objects.new("IconCam", cam_data)
scene.collection.objects.link(cam)

# 贴图物品的平面是 XY、法线 +Z：相机必须以 +Z 为主轴，屏幕上方 = 世界 +Y。
# （不能用 to_track_quat("-Z","Y")——它把屏幕上方对齐到世界 +Z，剑会圃 90 度）
phi = math.radians(CAM_AZIMUTH_DEG)
theta = math.radians(CAM_ELEVATION_DEG)
dist = 4.0
cam_pos = Vector((math.sin(phi) * math.cos(theta) * dist,
                  math.sin(theta) * dist,
                  math.cos(phi) * math.cos(theta) * dist))
forward = (Vector((0, 0, 0)) - cam_pos).normalized()
z_axis = -forward
up_ref = Vector((0, 1, 0))
x_axis = up_ref.cross(z_axis).normalized()
y_axis = z_axis.cross(x_axis).normalized()
from mathutils import Matrix  # noqa: E402
cam_rot = Matrix((x_axis, y_axis, z_axis)).transposed().to_4x4()
cam.location = cam_pos
cam.rotation_euler = cam_rot.to_euler()
scene.camera = cam


def add_area(name, location, power, size, color=(1, 1, 1)):
    ld = bpy.data.lights.new(name, type="AREA")
    ld.energy = power
    ld.size = size
    ld.color = color
    ob = bpy.data.objects.new(name, ld)
    scene.collection.objects.link(ob)
    ob.location = location
    ob.rotation_euler = (Vector((0, 0, 0)) - Vector(location)).to_track_quat("-Z", "Y").to_euler()
    return ob


add_area("Key", (-0.9, -1.1, 2.1), 260.0, 2.2)
add_area("Fill", (1.7, -1.1, 0.3), 90.0, 2.4, (0.78, 0.88, 1.0))
add_area("Rim", (0.5, 1.8, 1.2), 180.0, 1.4, (0.80, 0.90, 1.0))

# ---------------------------------------------------------------- 合成：Glare 泛光
def _set_glare(node, type_candidates, settings):
    """Blender 5.x 的 Glare 用 MENU 输入口指定类型（属性 glare_type 已移除）。"""
    chosen = None
    sock = node.inputs.get("Type")
    if sock is not None:
        for cand in type_candidates:
            try:
                sock.default_value = cand
                chosen = cand
                break
            except Exception:
                continue
    for key, value in settings.items():
        target = node.inputs.get(key)
        if target is not None:
            try:
                target.default_value = value
            except Exception:
                pass
    return chosen


glare_ok = False
glare_err = None
glare_type = None
try:
    ng = bpy.data.node_groups.new("PromoIconComp", "CompositorNodeTree")
    scene.compositing_node_group = ng
    scene.use_nodes = True
    rl = ng.nodes.new("CompositorNodeRLayers")
    glare = ng.nodes.new("CompositorNodeGlare")
    glare_type = _set_glare(glare, ("Fog Glow", "FOG_GLOW", "Bloom", "BLOOM"), {
        "Threshold": 0.80,
        "Size": 0.62,
        "Mix": -0.45,
        "Strength": 1.0,
        "Quality": "High",
    })
    comp = None
    for comp_id in ("CompositorNodeComposite", "NodeGroupOutput"):
        try:
            comp = ng.nodes.new(comp_id)
            break
        except Exception:
            comp = None
    if comp is None:
        raise RuntimeError("找不到合成输出节点")
    if comp.bl_idname == "NodeGroupOutput":
        # 合成器在 5.x 是节点组，输出需要组接口里的 Image 插槽
        if not any(sk.name == "Image" for sk in ng.interface.items_tree if sk.in_out == "OUTPUT"):
            ng.interface.new_socket(name="Image", in_out="OUTPUT", socket_type="NodeSocketColor")
    ng.links.new(rl.outputs["Image"], glare.inputs["Image"])
    ng.links.new(glare.outputs["Image"], comp.inputs["Image"])
    glare_ok = True
except Exception as exc:  # noqa: BLE001
    glare_err = repr(exc)

# ---------------------------------------------------------------- 保存 + 渲染
blend_path = OUT_DIR + "/promo_icon.blend"
if SAVE_BLEND:
    bpy.ops.wm.save_as_mainfile(filepath=blend_path)
    try:
        img.pack()
    except Exception:
        pass

out_png = OUT_DIR + "/icon_%s_%d.png" % (MODE, RES)
scene.render.filepath = out_png
bpy.ops.render.render(write_still=True)

result = {
    "ok": True,
    "scene": scene.name,
    "texture_size": [W, H],
    "opaque_pixels": len(mask),
    "java_hash": HASH,
    "h0": round(H0, 4),
    "ring_offset_model_units": round(ring_t, 6),
    "ring_offset_px": THICKNESS * THICKNESS_SCALE,
    "mode": MODE,
    "view_transform": view_tf,
    "glare": glare_ok,
    "glare_type": glare_type,
    "glare_error": glare_err,
    "objects": [o.name for o in scene.collection.all_objects],
    "blend": blend_path,
    "rendered": out_png,
}
