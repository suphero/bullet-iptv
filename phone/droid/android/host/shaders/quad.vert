#version 450

layout(push_constant) uniform Pc {
    vec2 viewport_dp;
    float scale;
    uint flags;
    uint base; // where the instances begin in the storage buffer, in vec4
} pc;

layout(location = 0) in vec4 in_rect;
layout(location = 1) in vec4 in_clip;
layout(location = 2) in vec4 in_radii;
layout(location = 3) in vec4 in_border;
layout(location = 4) in vec4 in_fill;
layout(location = 5) in vec4 in_second_ink;
layout(location = 6) in vec4 in_shadow;
layout(location = 7) in uvec2 in_meta;
layout(location = 8) in vec4 in_clip_radii;

// IPTV: on a tablet the graphics unit is the narrow place. One program that can draw everything needs so much room for
// itself that even a flat colour takes milliseconds a screen. So the inside of large areas and pictures is drawn by
// small programs of its own (PART in quad.frag), and the large one draws what is left, reading the instance itself.
layout(location = 0) out vec2 v_pt;
layout(location = 1) out vec4 v_fill;
layout(location = 2) out vec2 v_tex; // where in the picture, in its pixels; how far along the gradient
layout(location = 3) flat out uint v_at;

// Bits 0..1 of pc.flags encode swapchain preTransform rotation (0/90/180/270 deg CW).
const uint PC_ROT_MASK = 3u;

const vec2 k_corners[6] = vec2[6](
    vec2(0.0, 0.0),
    vec2(1.0, 0.0),
    vec2(0.0, 1.0),
    vec2(1.0, 0.0),
    vec2(1.0, 1.0),
    vec2(0.0, 1.0)
);

const uint TRIANGLE = 100u;
const uint IMAGE = 101u;
const uint STROKE = 102u;
const uint GRADIENT = 5u;

// Convert straight color before interpolation. Coverage and alpha stay linear.
vec4 encoded(vec4 c) {
    if (c.a <= 0.0) return vec4(0.0);
    vec3 l = max(c.rgb / c.a, vec3(0.0));
    vec3 rgb = mix(l * 12.92, 1.055 * pow(l, vec3(1.0 / 2.4)) - 0.055, greaterThan(l, vec3(0.0031308)));
    return vec4(rgb * c.a, c.a);
}

// Vertices 0..5 are the whole instance, 6..53 its rim in eight pieces (corners, then sides), 54..71 its inside in three.
const int RIM = 6, INSIDE = 54;

// The part without edges, corners and clipping is a cross: `core` keeps clear of the corners on every side, `near` only
// of the soft edge. `first` and `last` are the corners of what is seen at all.
void piece(uint kind, int n, inout vec2 first, inout vec2 last) {
    float soft = 1.0 / max(pc.scale, 1.0);
    vec2 a = in_rect.xy, b = in_rect.xy + in_rect.zw;
    vec4 near = vec4(a, b), core = near;
    if (kind != IMAGE) {
        float edge = max(in_border.x, 0.0) + soft;
        float corner = max(max(max(in_radii.x, in_radii.y), max(in_radii.z, in_radii.w)), max(in_border.x, 0.0)) + soft;
        near += vec4(edge, edge, -edge, -edge);
        core += vec4(corner, corner, -corner, -corner);
    }
    float r = max(max(in_clip_radii.x, in_clip_radii.y), max(in_clip_radii.z, in_clip_radii.w));
    float edge = r > 0.01 ? soft : 0.0, corner = r > 0.01 ? r + soft : 0.0;
    near = vec4(max(near.xy, first + edge), min(near.zw, last - edge));
    core = vec4(max(core.xy, first + corner), min(core.zw, last - corner));
    if (core.x >= core.z || core.y >= core.w) {
        // Nothing but rim: its last corner is all of it.
        near = vec4(first, first);
        core = near;
    }
    vec2 o = first, e = last;
    if (n >= 8) {
        if (n == 8) { first = vec2(near.x, core.y); last = vec2(near.z, core.w); }
        else if (n == 9) { first = vec2(core.x, near.y); last = vec2(core.z, core.y); }
        else { first = vec2(core.x, core.w); last = vec2(core.z, near.w); }
    } else if (n < 4) {
        bool right = (n & 1) != 0, low = (n & 2) != 0;
        first = vec2(right ? core.z : o.x, low ? core.w : o.y);
        last = vec2(right ? e.x : core.x, low ? e.y : core.y);
    } else if (n < 6) {
        first = vec2(core.x, n == 4 ? o.y : near.w);
        last = vec2(core.z, n == 4 ? near.y : e.y);
    } else {
        first = vec2(n == 6 ? o.x : near.z, core.y);
        last = vec2(n == 6 ? near.x : e.x, core.w);
    }
}

void main() {
    v_fill = in_fill;
    v_at = pc.base + 9u * uint(gl_InstanceIndex);
    v_tex = vec2(0.0);

    uint kind = in_meta.x;
    vec2 pt;
    if (kind == TRIANGLE) {
        pt = gl_VertexIndex == 0 ? in_rect.xy : gl_VertexIndex == 1 ? in_rect.zw : in_radii.xy;
        v_fill = gl_VertexIndex == 0 ? in_fill : gl_VertexIndex == 1 ? in_second_ink : in_shadow;
    } else if (kind == STROKE) {
        float pad = in_radii.z + 1.5 / max(pc.scale, 1.0);
        vec2 c = k_corners[gl_VertexIndex];
        if (in_shadow.y == 0.0) {
            vec2 ab = in_radii.xy - in_rect.xy;
            float l2 = dot(ab, ab);
            if (l2 > 1e-8) {
                vec2 dir = ab * inversesqrt(l2);
                vec2 nrm = vec2(-dir.y, dir.x);
                pt = mix(in_rect.xy - dir * pad, in_radii.xy + dir * pad, c.x) + nrm * ((c.y * 2.0 - 1.0) * pad);
            } else {
                pt = mix(in_rect.xy - pad, in_rect.xy + pad, c);
            }
        } else if (in_shadow.y == 2.0) {
            pt = mix(in_rect.xy - in_radii.x - pad, in_rect.xy + in_radii.x + pad, c);
        } else {
            vec2 lo = min(in_rect.xy, min(in_rect.zw, in_radii.xy)) - pad;
            vec2 hi = max(in_rect.xy, max(in_rect.zw, in_radii.xy)) + pad;
            pt = mix(lo, hi, c);
        }
    } else {
        if (!(in_rect.z > 0.0 && in_rect.w > 0.0) || kind == 1u) {
            v_pt = vec2(0.0);
            gl_Position = vec4(-2.0, -2.0, 0.0, 1.0);
            return;
        }
        float pad = kind == IMAGE ? 0.0 : 1.5;
        if (kind == 0u && in_shadow.x > 0.01 && in_shadow.w > 0.001) {
            pad = in_shadow.x * 2.4 + abs(in_shadow.y) + max(in_shadow.z, 0.0) + 2.0;
        }
        vec2 first = in_rect.xy - pad, last = in_rect.xy + in_rect.zw + pad;
        if (in_clip.z > 0.0 && in_clip.w > 0.0 && in_clip.z < 1e9 && in_clip.w < 1e9) {
            // Nothing of it is seen outside the clip.
            first = max(first, in_clip.xy);
            last = max(first, min(last, in_clip.xy + in_clip.zw));
        }
        vec2 c = k_corners[gl_VertexIndex % 6];
        if (gl_VertexIndex >= RIM) piece(kind, (gl_VertexIndex - RIM) / 6, first, last);
        pt = mix(first, last, c);
        if (kind == GRADIENT) v_tex.x = in_shadow.x > 0.5 ? (pt.y - in_rect.y) / max(in_rect.w, 1.0) : (pt.x - in_rect.x) / max(in_rect.z, 1.0);
        if (kind == IMAGE) v_tex = mix(in_radii.xy, in_radii.zw, (pt - in_rect.xy) / in_rect.zw) * in_border.xy;
    }
    if ((pc.flags & 4u) != 0u) {
        v_fill = encoded(v_fill);
    }
    vec2 vp = max(pc.viewport_dp, vec2(1.0));

    v_pt = pt;
    // Vulkan NDC has top-left (-1, -1) and bottom-right (+1, +1), matching logical dp.
    vec2 ndc = (pt / vp) * 2.0 - 1.0;
    uint rot = pc.flags & PC_ROT_MASK;
    if (rot == 1u) {
        ndc = vec2(-ndc.y, ndc.x);
    } else if (rot == 2u) {
        ndc = -ndc;
    } else if (rot == 3u) {
        ndc = vec2(ndc.y, -ndc.x);
    }
    gl_Position = vec4(ndc, 0.0, 1.0);
}
