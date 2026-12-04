#version 150

// 属性声明与 1.20.1/1.21.1 原版实体 vsh 逐项一致：
// UV1(overlay)/UV2(lightmap) 是整数属性，声明类型错误或缺声明会让
// 1.20.1 的属性绑定错位（本项目 2026-11-29 "方形轮廓"根因之一）。
in vec3 Position;
in vec4 Color;
in vec2 UV0;
in ivec2 UV1;
in ivec2 UV2;
in vec3 Normal;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;

out vec4 vertexColor;
out vec2 texCoord0;

void main() {
    gl_Position = ProjMat * ModelViewMat * vec4(Position, 1.0);
    vertexColor = Color;
    texCoord0 = UV0;
}
