#version 100
// Local pixelation and weighted 3x3 blur for selected normalized regions.
// Licensed under the Apache License, Version 2.0.
precision mediump float;
uniform sampler2D uTexSampler;
uniform vec2 uFrameSize;
uniform vec4 uRegion0;
uniform vec4 uRegion1;
uniform vec4 uRegion2;
uniform vec4 uRegion3;
uniform vec4 uRegion4;
uniform vec4 uRegion5;
uniform vec4 uRegion6;
uniform vec4 uRegion7;
uniform vec4 uRegion8;
uniform vec4 uRegion9;
uniform vec4 uRegion10;
uniform vec4 uRegion11;
uniform int uRegionCount;
uniform int uMode; // 0 = pixelate, 1 = blur
uniform float uBlockSizePx;
uniform int uEnhanceLevel; // 0 = off, 1 = balanced, 2 = strong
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

vec4 applyRegion(vec4 originalColor, vec4 r, vec2 uv) {
  vec2 minUv = vec2(r.x, 1.0 - r.w);
  vec2 maxUv = vec2(r.z, 1.0 - r.y);
  float feather = max(2.0 / min(uFrameSize.x, uFrameSize.y), 0.002);
  float edgeDistance = min(
    min(uv.x - minUv.x, maxUv.x - uv.x),
    min(uv.y - minUv.y, maxUv.y - uv.y)
  );
  if (uv.x >= minUv.x - feather && uv.x <= maxUv.x + feather &&
      uv.y >= minUv.y - feather && uv.y <= maxUv.y + feather) {
    vec4 retouched;
    if (uMode == 0) {
      vec2 pixel = floor(uv * uFrameSize / uBlockSizePx) * uBlockSizePx;
      vec2 snappedUv = (pixel + vec2(uBlockSizePx * 0.5)) / uFrameSize;
      retouched = texture2D(uTexSampler, clamp(snappedUv, vec2(0.0), vec2(1.0)));
    } else {
      retouched = blurAt(uv);
    }
    float blend = smoothstep(-feather, feather, edgeDistance);
    return mix(originalColor, retouched, blend);
  }
  return originalColor;
}

bool isRetouchRegion(vec2 uv) {
  vec2 minUv;
  vec2 maxUv;
  if (uRegionCount > 0) { minUv = vec2(uRegion0.x, 1.0-uRegion0.w); maxUv = vec2(uRegion0.z, 1.0-uRegion0.y); if (uv.x>=minUv.x && uv.x<=maxUv.x && uv.y>=minUv.y && uv.y<=maxUv.y) return true; }
  if (uRegionCount > 1) { minUv = vec2(uRegion1.x, 1.0-uRegion1.w); maxUv = vec2(uRegion1.z, 1.0-uRegion1.y); if (uv.x>=minUv.x && uv.x<=maxUv.x && uv.y>=minUv.y && uv.y<=maxUv.y) return true; }
  if (uRegionCount > 2) { minUv = vec2(uRegion2.x, 1.0-uRegion2.w); maxUv = vec2(uRegion2.z, 1.0-uRegion2.y); if (uv.x>=minUv.x && uv.x<=maxUv.x && uv.y>=minUv.y && uv.y<=maxUv.y) return true; }
  if (uRegionCount > 3) { minUv = vec2(uRegion3.x, 1.0-uRegion3.w); maxUv = vec2(uRegion3.z, 1.0-uRegion3.y); if (uv.x>=minUv.x && uv.x<=maxUv.x && uv.y>=minUv.y && uv.y<=maxUv.y) return true; }
  if (uRegionCount > 4) { minUv = vec2(uRegion4.x, 1.0-uRegion4.w); maxUv = vec2(uRegion4.z, 1.0-uRegion4.y); if (uv.x>=minUv.x && uv.x<=maxUv.x && uv.y>=minUv.y && uv.y<=maxUv.y) return true; }
  if (uRegionCount > 5) { minUv = vec2(uRegion5.x, 1.0-uRegion5.w); maxUv = vec2(uRegion5.z, 1.0-uRegion5.y); if (uv.x>=minUv.x && uv.x<=maxUv.x && uv.y>=minUv.y && uv.y<=maxUv.y) return true; }
  if (uRegionCount > 6) { minUv = vec2(uRegion6.x, 1.0-uRegion6.w); maxUv = vec2(uRegion6.z, 1.0-uRegion6.y); if (uv.x>=minUv.x && uv.x<=maxUv.x && uv.y>=minUv.y && uv.y<=maxUv.y) return true; }
  if (uRegionCount > 7) { minUv = vec2(uRegion7.x, 1.0-uRegion7.w); maxUv = vec2(uRegion7.z, 1.0-uRegion7.y); if (uv.x>=minUv.x && uv.x<=maxUv.x && uv.y>=minUv.y && uv.y<=maxUv.y) return true; }
  if (uRegionCount > 8) { minUv = vec2(uRegion8.x, 1.0-uRegion8.w); maxUv = vec2(uRegion8.z, 1.0-uRegion8.y); if (uv.x>=minUv.x && uv.x<=maxUv.x && uv.y>=minUv.y && uv.y<=maxUv.y) return true; }
  if (uRegionCount > 9) { minUv = vec2(uRegion9.x, 1.0-uRegion9.w); maxUv = vec2(uRegion9.z, 1.0-uRegion9.y); if (uv.x>=minUv.x && uv.x<=maxUv.x && uv.y>=minUv.y && uv.y<=maxUv.y) return true; }
  if (uRegionCount > 10) { minUv = vec2(uRegion10.x, 1.0-uRegion10.w); maxUv = vec2(uRegion10.z, 1.0-uRegion10.y); if (uv.x>=minUv.x && uv.x<=maxUv.x && uv.y>=minUv.y && uv.y<=maxUv.y) return true; }
  if (uRegionCount > 11) { minUv = vec2(uRegion11.x, 1.0-uRegion11.w); maxUv = vec2(uRegion11.z, 1.0-uRegion11.y); if (uv.x>=minUv.x && uv.x<=maxUv.x && uv.y>=minUv.y && uv.y<=maxUv.y) return true; }
  return false;
}

vec4 enhanceColor(vec2 uv, vec4 source) {
  if (uEnhanceLevel == 0 || isRetouchRegion(uv)) return source;
  vec2 px = 1.0 / uFrameSize;
  vec3 north = texture2D(uTexSampler, clamp(uv + vec2(0.0, px.y), 0.0, 1.0)).rgb;
  vec3 south = texture2D(uTexSampler, clamp(uv - vec2(0.0, px.y), 0.0, 1.0)).rgb;
  vec3 east = texture2D(uTexSampler, clamp(uv + vec2(px.x, 0.0), 0.0, 1.0)).rgb;
  vec3 west = texture2D(uTexSampler, clamp(uv - vec2(px.x, 0.0), 0.0, 1.0)).rgb;
  vec3 neighborhood = (north + south + east + west) * 0.25;
  float strength = uEnhanceLevel == 1 ? 0.34 : 0.58;
  vec3 detail = source.rgb + (source.rgb - neighborhood) * strength;
  float contrast = uEnhanceLevel == 1 ? 1.035 : 1.075;
  detail = (detail - 0.5) * contrast + 0.5;
  float luminance = dot(detail, vec3(0.299, 0.587, 0.114));
  float saturation = uEnhanceLevel == 1 ? 1.035 : 1.07;
  detail = mix(vec3(luminance), detail, saturation);
  return vec4(clamp(detail, 0.0, 1.0), source.a);
}

void main() {
  vec2 uv = vTexSamplingCoord;
  vec4 color = texture2D(uTexSampler, uv);
  if (uRegionCount > 0) color = applyRegion(color, uRegion0, uv);
  if (uRegionCount > 1) color = applyRegion(color, uRegion1, uv);
  if (uRegionCount > 2) color = applyRegion(color, uRegion2, uv);
  if (uRegionCount > 3) color = applyRegion(color, uRegion3, uv);
  if (uRegionCount > 4) color = applyRegion(color, uRegion4, uv);
  if (uRegionCount > 5) color = applyRegion(color, uRegion5, uv);
  if (uRegionCount > 6) color = applyRegion(color, uRegion6, uv);
  if (uRegionCount > 7) color = applyRegion(color, uRegion7, uv);
  if (uRegionCount > 8) color = applyRegion(color, uRegion8, uv);
  if (uRegionCount > 9) color = applyRegion(color, uRegion9, uv);
  if (uRegionCount > 10) color = applyRegion(color, uRegion10, uv);
  if (uRegionCount > 11) color = applyRegion(color, uRegion11, uv);
  gl_FragColor = enhanceColor(uv, color);
}
