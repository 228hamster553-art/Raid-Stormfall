#version 150

in vec3 Position;
in vec2 UV0;
in vec4 Color;

uniform mat4 ModelViewMat;
uniform mat4 ProjMat;

out vec2 texturePoint;
out vec4 shade;

void main() {
    vec4 viewPoint = ModelViewMat * vec4(Position, 1.0);
    gl_Position = ProjMat * viewPoint;
    texturePoint = UV0;
    shade = Color;
}
