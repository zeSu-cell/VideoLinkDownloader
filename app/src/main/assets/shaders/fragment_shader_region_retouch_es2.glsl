#version 100
// Local pixelation and 3x3 Gaussian-like blur for selected normalized regions.
// Licensed under the Apache License, Version 2.0.
precision mediump float;
uniform sampler2D uTexSampler;
uniform vec2 uFrameSize;
uniform vec4 uRegions[12]; // left, top, right, bottom; top-left origin
uniform int uRegionCount;
uniform int uMode; // 0 = pixelate, 1 = blur
uniform float uBlockSizePx;
varying vec2 vTexSamplingCoord;

vec4 blurAt(vec2 uv) {
  vec2 stepUv = vec2(uBlockSizePx) / uFrameSize;
  vec4 sum = vec4(0.0);
  sum += texture2D(uTexSampler, uv + stepUv * vec2(-1.0, -1.0));
  sum += 2.0 * texture2D(uTexSampler, uv + stepUv * vec2(0.0, -1.0));
  sum += texture2D(uTexSampler, uv + stepUv * vec2(1.0, -1.0));
  sum += 2.0 * texture2D(uTexSampler, uv + stepUv * vec2(-1.0, 0.0));
  sum += 4.0 * texture2D(uTexSampler, uv);
  sum += 2.0 * texture2D(uTexSampler, uv + stepUv * vec2(1.0, 0.0));
  sum += texture2D(uTexSampler, uv + stepUv * vec2(-1.0, 1.0));
  sum += 2.0 * texture2D(uTexSampler, uv + stepUv * vec2(0.0, 1.0));
  sum += texture2D(uTexSampler, uv + stepUv * vec2(1.0, 1.0));
  return sum / 16.0;
}

void main() {
  vec2 uv = vTexSamplingCoord;
  vec4 color = texture2D(uTexSampler, uv);
  for (int i = 0; i < 12; i++) {
    if (i >= uRegionCount) break;
    vec4 r = uRegions[i];
    vec2 minUv = vec2(r.x, 1.0 - r.w);
    vec2 maxUv = vec2(r.z, 1.0 - r.y);
    if (uv.x >= minUv.x && uv.x <= maxUv.x &&
        uv.y >= minUv.y && uv.y <= maxUv.y) {
      if (uMode == 0) {
        vec2 pixel = floor(uv * uFrameSize / uBlockSizePx) * uBlockSizePx;
        vec2 snappedUv = (pixel + vec2(uBlockSizePx * 0.5)) / uFrameSize;
        color = texture2D(uTexSampler, clamp(snappedUv, vec2(0.0), vec2(1.0)));
      } else {
        color = blurAt(uv);
      }
    }
  }
  gl_FragColor = color;
}
