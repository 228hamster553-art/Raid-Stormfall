#version 150

uniform sampler2D DiffuseSampler;
uniform vec2 InSize;
uniform float Radius;
in vec2 texCoord;
out vec4 fragColor;

void main() {
    float edge = smoothstep(0.20, 0.72, length(texCoord - vec2(0.5)));
    vec2 d = (0.25 + 2.45 * edge) * Radius / InSize;
    vec4 sampleSum = texture(DiffuseSampler, texCoord) * 0.26;
    sampleSum += (texture(DiffuseSampler, texCoord+vec2(d.x,0)) +
                  texture(DiffuseSampler, texCoord-vec2(d.x,0)) +
                  texture(DiffuseSampler, texCoord+vec2(0,d.y)) +
                  texture(DiffuseSampler, texCoord-vec2(0,d.y))) * 0.115;
    sampleSum += (texture(DiffuseSampler, texCoord+d*0.73) +
                  texture(DiffuseSampler, texCoord-d*0.73) +
                  texture(DiffuseSampler, texCoord+vec2(d.x,-d.y)*0.73) +
                  texture(DiffuseSampler, texCoord+vec2(-d.x,d.y)*0.73)) * 0.07;
    fragColor = sampleSum;
}
