#version 150

uniform sampler2D Sampler0;
uniform vec4 ColorModulator;

in vec2 texturePoint;
in vec4 shade;
out vec4 fragColor;

void main() {
    // Preserve the faint edges of both the curtain and distant smoke.
    fragColor = texture(Sampler0, texturePoint) * shade * ColorModulator;
}
