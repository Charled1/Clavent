// SPDX-License-Identifier: MPL-2.0
#include "render.h"
#include "gl.h"
#include <math.h>
#include <stddef.h>
#include <stdio.h>
#include <stdlib.h>
#include <string.h>

#define MAX_MESHES 256
#define MAX_VERTICES 65536
#define MAX_DRAWS 2048
#define MAX_QUADS 1024
#define MAX_PUFFS 1024
#define MAX_CLEARS 1024 // see-through parts in one picture
#define MAX_GLYPHS 256
#define MAX_POSES 65536 // samples of all clips of all models
#define MAX_PICTURES 16 // the same as PICTURES in core/glb.blood
#define MAX_PARTS 32
#define MAX_JOINTS 72 // the same as JOINTS in core/rig.blood
#define MAX_LAMPS 8 // that light one thing; the 8 in FRAGMENT
#define MAX_POSED 4096 // joints of all characters in one picture

// What can be seen through, as in core/draw.blood, and sets of these.
enum { SOLID, CUT, CLEAR };
#define ONLY(kind) (1u << (kind))

// A part is a run of vertices that share a picture and one of the kinds above. `centre` is its middle.
typedef struct { GLint first; GLsizei count; GLuint picture; uint32_t kind; float centre[3]; } Part;
// `centre` and `radius` are a ball around the mesh, to skip what is out of view.
static struct { GLuint array; GLsizei count; int parts; unsigned kinds; Part part[MAX_PARTS]; float centre[3], radius; } meshes[MAX_MESHES];
static GLuint white, pictures[MAX_PICTURES]; // the pictures of the model being loaded
static uint32_t mesh_count;
// `paint` draws the picture; `cast` only fills the shadow map with depth. Both have a twin with holes, as a phone
// draws whatever may have holes more slowly. `veil` draws what is see-through.
typedef struct { GLuint id; GLint clip, model, tint, eye, sun, sky, skinned, joints, shade, shadow, picture, haze_end, kind, fade, sun_color, air, glow, lit, lamps; } Program;
static Program paint, paint_cut, cast, cast_cut, veil;
static GLuint shadow_map, shadow_target;
static GLsizei shadow_size;
// `flat_program` draws the interface: rectangles and letters, all in one go.
typedef engine_ui_Quad Quad;
static GLuint flat_program, flat_array, flat_buffer, letters;
static GLint flat_screen, flat_letters;
// `puff_program` draws particles, also all in one go.
typedef engine_puff_Puff Puff;
static GLuint puff_program, puff_array, puff_buffer;
static GLint puff_clip, puff_eye, puff_sky, puff_light, puff_haze_end;
static engine_font_Glyph glyphs[MAX_GLYPHS];
static size_t glyph_count;
static engine_rig_Rig rigs[MAX_MESHES]; // of each mesh; most have no joints
static engine_space_Mat4 baked[MAX_POSES], posed[MAX_POSED];
static size_t baked_count;

static const char *VERTEX =
    "layout(location=0) in vec3 at; layout(location=1) in vec3 normal; layout(location=2) in vec3 color;\n"
    "layout(location=3) in vec4 bones; layout(location=4) in vec4 weights; layout(location=5) in vec2 uv; layout(location=6) in float alpha; layout(location=7) in vec3 glow;\n"
    "uniform mat4 clip, model, shade; uniform vec4 joints[216]; uniform vec3 tint; uniform float skinned;\n"
    "out vec3 v_at, v_normal, v_color, v_shade; out vec2 v_uv; out float v_alpha; out vec3 v_glow;\n"
    "void main() {\n"
    "  mat4 place = model;\n"
    "  if (skinned > 0.5) {\n"
    "    // Three rows for each joint, because a phone may have room for no more than 256 of them in all.\n"
    "    ivec4 b = ivec4(bones + 0.5) * 3;\n"
    "    vec4 row[3];\n"
    "    for (int i = 0; i < 3; i++) row[i] = joints[b.x + i] * weights.x + joints[b.y + i] * weights.y + joints[b.z + i] * weights.z + joints[b.w + i] * weights.w;\n"
    "    place = model * transpose(mat4(row[0], row[1], row[2], vec4(0.0, 0.0, 0.0, 1.0)));\n"
    "  }\n"
    "  vec4 world = place * vec4(at, 1.0);\n"
    "  v_at = world.xyz; v_normal = mat3(place) * normal; v_color = color * tint; v_uv = uv; v_alpha = alpha; v_glow = glow;\n"
    "  // Looking up the shadow a little outside the surface keeps it from shading itself.\n"
    "  v_shade = (shade * (world + vec4(normalize(v_normal) * 0.03, 0.0))).xyz * 0.5 + 0.5;\n"
    "  gl_Position = clip * world;\n"
    "}\n";
static const char *FRAGMENT =
    "in vec3 v_glow; uniform vec3 sun_color, air; uniform float glow; uniform int lit; uniform vec4 lamps[24]; in vec3 v_at, v_normal, v_color, v_shade; in vec2 v_uv; in float v_alpha; uniform float kind, fade; uniform sampler2DShadow shadow; uniform sampler2D picture; uniform vec3 eye, sun, sky; uniform float haze_end; out vec4 result;\n"
    "float sunlight() {\n"
    "  vec2 edge = abs(v_shade.xy - 0.5) * 2.0;\n"
    "  float inside = 1.0 - smoothstep(0.85, 0.98, max(edge.x, edge.y));\n"
    "  if (inside <= 0.0 || v_shade.z >= 1.0) return 1.0;\n"
    "  vec2 step = 0.75 / vec2(textureSize(shadow, 0));\n"
    "  float sum = texture(shadow, v_shade + vec3(-step.x, -step.y, 0.0)) + texture(shadow, v_shade + vec3(step.x, -step.y, 0.0))\n"
    "            + texture(shadow, v_shade + vec3(-step.x, step.y, 0.0)) + texture(shadow, v_shade + vec3(step.x, step.y, 0.0));\n"
    "  return mix(1.0, sum * 0.25, inside);\n"
    "}\n"
    "void main() {\n"
    "  vec4 skin = texture(picture, v_uv);\n"
    "  float alpha = 1.0;\n"
    "#ifdef CUT\n"
    "  if (skin.a * v_alpha < 0.5) discard;\n"
    "#endif\n"
    "#ifdef VEIL\n"
    "  if (kind > 0.5) alpha = skin.a * v_alpha;\n"
    "  if (kind < 1.5 && alpha < 0.5) discard;\n"
    "  if (kind < 1.5) alpha = 1.0;\n"
    "#endif\n"
    "  vec3 n = normalize(v_normal);\n"
    "  float sunny = sunlight();\n"
    "  vec3 light = max(dot(n, sun), 0.0) * sunny * 0.75 * sun_color + mix(0.22, 0.38, n.y * 0.5 + 0.5) * air;\n"
    "  vec3 look = normalize(eye - v_at), sparkle = vec3(0.0);\n"
    "  for (int i = 0; i < lit; i++) {\n"
    "    // Three rows for each lamp: place and reach, colour and edge, way.\n"
    "    vec4 place = lamps[i * 3], color = lamps[i * 3 + 1];\n"
    "    vec3 way = place.xyz - v_at;\n"
    "    float far = length(way), near = clamp(1.0 - far / place.w, 0.0, 1.0);\n"
    "    if (near <= 0.0) continue;\n    way /= max(far, 0.001);\n"
    "    vec3 shine = color.rgb * near * near * smoothstep(color.w, mix(color.w, 1.0, 0.35), dot(-way, lamps[i * 3 + 2].xyz));\n"
    "    light += shine * max(dot(n, way) * 0.85 + 0.15, 0.0);\n"
    "    sparkle += shine * pow(max(dot(reflect(-way, n), look), 0.0), 90.0);\n"
    "  }\n"
    "  vec3 color = v_color * skin.rgb * light + v_glow * glow;\n"
    "#ifdef VEIL\n"
    "  if (kind > 1.5) {\n"
    "    // Seen from the side, glass and water show the sky, and somewhere the sun.\n"
    "    float rim = 0.75 * pow(1.0 - max(dot(n, look), 0.0), 4.0);\n"
    "    float glint = pow(max(dot(reflect(-sun, n), look), 0.0), 180.0) * sunny;\n"
    "    color = mix(mix(color, sky, rim), sun_color, glint) + sparkle;\n"
    "    alpha = max(alpha + (1.0 - alpha) * rim, max(glint, min(max(sparkle.r, sparkle.g), 1.0)));\n"
    "  }\n"
    "  alpha *= fade;\n"
    "#endif\n"
    "  float haze = smoothstep(haze_end * 0.43, haze_end, distance(eye, v_at));\n"
    "  result = vec4(mix(color, sky, haze), alpha);\n"
    "}\n";

// `box` is the place and the size, `kind` how soft and how glowing.
static const char *PUFF_VERTEX =
    "layout(location=0) in vec4 box; layout(location=1) in vec4 color; layout(location=2) in vec2 kind;\n"
    "uniform mat4 clip; uniform vec3 eye; out vec2 v_corner; out vec3 v_at; flat out vec4 v_color; flat out vec2 v_kind;\n"
    "void main() {\n"
    "  v_corner = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1)) * 2.0 - 1.0;\n"
    "  vec3 back = normalize(eye - box.xyz);\n"
    "  vec3 right = normalize(cross(abs(back.y) > 0.99 ? vec3(0.0, 0.0, 1.0) : vec3(0.0, 1.0, 0.0), back));\n"
    "  v_at = box.xyz + (right * v_corner.x + cross(back, right) * v_corner.y) * box.w * 0.5;\n"
    "  v_color = color; v_kind = kind; gl_Position = clip * vec4(v_at, 1.0);\n"
    "}\n";
static const char *PUFF_FRAGMENT =
    "in vec2 v_corner; in vec3 v_at; flat in vec4 v_color; flat in vec2 v_kind; uniform vec3 eye, sky, light; uniform float haze_end; out vec4 result;\n"
    "void main() {\n"
    "  float cover = v_color.a * (1.0 - smoothstep(1.0 - clamp(v_kind.x, 0.03, 1.0), 1.0, length(v_corner)));\n"
    "  float haze = smoothstep(haze_end * 0.43, haze_end, distance(eye, v_at));\n"
    "  // Glowing ones add their light, so haze takes it away; others are as bright as the day and turn into haze.\n"
    "  result = vec4(mix(v_color.rgb * mix(light, vec3(1.0), v_kind.y), sky, haze * (1.0 - v_kind.y)) * (1.0 - haze * v_kind.y) * cover, cover * (1.0 - v_kind.y));\n"
    "}\n";

static const char *FLAT_VERTEX =
    "layout(location=0) in vec4 box; layout(location=1) in vec4 find; layout(location=2) in vec4 color; layout(location=3) in vec3 kind;\n"
    "uniform vec2 screen; out vec2 v_at, v_uv; flat out vec2 v_half; flat out vec4 v_color; flat out vec3 v_kind;\n"
    "void main() {\n"
    "  vec2 corner = vec2(float(gl_VertexID & 1), float(gl_VertexID >> 1));\n"
    "  // Everything below is in pixels, so edges are one pixel soft at any size.\n"
    "  v_half = box.zw * 0.5 * screen.y; v_at = (corner * 2.0 - 1.0) * v_half; v_uv = find.xy + find.zw * corner;\n"
    "  v_color = color; v_kind = vec3(kind.xy * screen.y, kind.z);\n"
    "  vec2 p = (box.xy + box.zw * corner) * screen.y / screen;\n"
    "  gl_Position = vec4(p.x * 2.0 - 1.0, 1.0 - p.y * 2.0, 0.0, 1.0);\n"
    "}\n";
static const char *FLAT_FRAGMENT =
    "in vec2 v_at, v_uv; flat in vec2 v_half; flat in vec4 v_color; flat in vec3 v_kind; uniform sampler2D letters; out vec4 result;\n"
    "void main() {\n"
    "  float cover;\n"
    "  vec2 across = fwidth(v_uv);\n"
    "  if (v_kind.z > 0.5) {\n"
    "    // The picture holds distances: 0.5 is the outline and one unit is ten texels.\n"
    "    float sharp = max(10.0 / (across.x * float(textureSize(letters, 0).x)), 1.0);\n"
    "    cover = clamp((texture(letters, v_uv).r - 0.5) * sharp + 0.5, 0.0, 1.0);\n"
    "  } else {\n"
    "    float radius = min(v_kind.x, min(v_half.x, v_half.y));\n"
    "    vec2 q = abs(v_at) - v_half + radius;\n"
    "    float d = length(max(q, 0.0)) + min(max(q.x, q.y), 0.0) - radius;\n"
    "    cover = v_kind.y > 0.0 ? smoothstep(0.0, 1.0, -d / (2.0 * v_kind.y)) : clamp(0.5 - d, 0.0, 1.0);\n"
    "  }\n"
    "  result = vec4(v_color.rgb, v_color.a * cover);\n"
    "}\n";

static const char *DEPTH_ONLY =
    "#ifdef CUT\n"
    "in vec2 v_uv; in float v_alpha; uniform sampler2D picture;\n"
    "void main() { if (texture(picture, v_uv).a * v_alpha < 0.5) discard; }\n"
    "#else\n"
    "void main() {}\n"
    "#endif\n";

int render_trapped(const char *where, char *error, int size) {
    int32_t code = blood_last_trap_code();
    if (code) snprintf(error, size, "trap %d in %s", (int)code, where);
    return code != 0;
}

static int attach(GLuint program, GLenum kind, const char *define, const char *text, char *error, int size) {
    GLuint shader = glCreateShader(kind);
    const char *pieces[] = {SHADER_HEADER, define, text};
    glShaderSource(shader, 3, pieces, NULL);
    glCompileShader(shader);
    GLint ok = 0;
    glGetShaderiv(shader, GL_COMPILE_STATUS, &ok);
    if (!ok) glGetShaderInfoLog(shader, size, NULL, error);
    glAttachShader(program, shader);
    glDeleteShader(shader);
    return ok;
}

static GLuint link(const char *define, const char *vertex, const char *fragment, char *error, int size) {
    GLuint id = glCreateProgram();
    if (!attach(id, GL_VERTEX_SHADER, define, vertex, error, size) || !attach(id, GL_FRAGMENT_SHADER, define, fragment, error, size)) return 0;
    glLinkProgram(id);
    GLint ok = 0;
    glGetProgramiv(id, GL_LINK_STATUS, &ok);
    if (!ok) glGetProgramInfoLog(id, size, NULL, error);
    return ok ? id : 0;
}

static int build(Program *p, const char *define, const char *fragment, char *error, int size) {
    if (!(p->id = link(define, VERTEX, fragment, error, size))) return 0;
#define FIND(name) p->name = glGetUniformLocation(p->id, #name)
    FIND(clip); FIND(model); FIND(tint); FIND(eye); FIND(sun); FIND(sky); FIND(skinned); FIND(shade); FIND(shadow); FIND(picture); FIND(haze_end); FIND(kind); FIND(fade); FIND(sun_color); FIND(air); FIND(glow); FIND(lit);
#undef FIND
    p->joints = glGetUniformLocation(p->id, "joints[0]");
    p->lamps = glGetUniformLocation(p->id, "lamps[0]");
    return 1;
}

static int make_shadow_map(char *error, int size) {
    shadow_size = (GLsizei)engine_shade_size();
    if (render_trapped("engine_shade_size", error, size)) return 0;
    glGenTextures(1, &shadow_map);
    glBindTexture(GL_TEXTURE_2D, shadow_map);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_DEPTH_COMPONENT24, shadow_size, shadow_size, 0, GL_DEPTH_COMPONENT, GL_UNSIGNED_INT, NULL);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_COMPARE_MODE, GL_COMPARE_REF_TO_TEXTURE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_COMPARE_FUNC, GL_LEQUAL);
    glGenFramebuffers(1, &shadow_target);
    glBindFramebuffer(GL_FRAMEBUFFER, shadow_target);
    glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, shadow_map, 0);
    const GLenum none = GL_NONE;
    glDrawBuffers(1, &none);
    glReadBuffer(GL_NONE);
    int ok = glCheckFramebufferStatus(GL_FRAMEBUFFER) == GL_FRAMEBUFFER_COMPLETE;
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    if (!ok) snprintf(error, size, "this GPU cannot draw a %d shadow map", (int)shadow_size);
    return ok;
}

static GLuint make_picture(const unsigned char *pixels, int width, int height) {
    GLuint id;
    glGenTextures(1, &id);
    glBindTexture(GL_TEXTURE_2D, id);
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, width, height, 0, GL_RGBA, GL_UNSIGNED_BYTE, pixels);
    glGenerateMipmap(GL_TEXTURE_2D);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR_MIPMAP_LINEAR);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
    return id;
}

static int load_pictures(const unsigned char *file, size_t bytes, const char *name, char *error, int size) {
    for (uint32_t id = 0; id < MAX_PICTURES; id++) {
        engine_draw_Size area = {0};
        int32_t working = engine_picture_size(file, bytes, id, &area), done = working;
        if (render_trapped(name, error, size)) return 0;
        if (!working) return 1;
        if (working > 0) {
            size_t room = (size_t)area.width * area.height * 4;
            unsigned char *raw = malloc((size_t)working), *pixels = malloc(room);
            done = raw && pixels ? engine_picture(file, bytes, id, raw, (size_t)working, pixels, room) : -2;
            int trapped = render_trapped(name, error, size);
            if (!trapped && done > 0) pictures[id] = make_picture(pixels, (int)area.width, (int)area.height);
            free(raw);
            free(pixels);
            if (trapped) return 0;
        }
        if (done <= 0) { snprintf(error, size, "cannot use picture %u in %s (%d)", (unsigned)id, name, (int)done); return 0; }
    }
    return 1;
}

static int make_parts(int mesh, const Vertex *vertices, int count, char *error, int size) {
    int n = 0;
    meshes[mesh].kinds = 0;
    for (int i = 0; i < count; i++) {
        if (i && vertices[i].image == vertices[i - 1].image && vertices[i].clear == vertices[i - 1].clear) continue;
        if (n == MAX_PARTS) { snprintf(error, size, "a mesh changes its material more than %d times", MAX_PARTS); return 0; }
        if (n) meshes[mesh].part[n - 1].count = i - meshes[mesh].part[n - 1].first;
        uint32_t image = vertices[i].image;
        meshes[mesh].part[n++] = (Part){i, count - i, image ? pictures[image - 1] : white, vertices[i].clear > CLEAR ? SOLID : vertices[i].clear, {0}};
        meshes[mesh].kinds |= ONLY(meshes[mesh].part[n - 1].kind);
    }
    for (int k = 0; k < n; k++) {
        Part *p = &meshes[mesh].part[k];
        for (int i = p->first; i < p->first + p->count; i++)
            for (int a = 0; a < 3; a++) p->centre[a] += (&vertices[i].at.x)[a] / (float)p->count;
    }
    meshes[mesh].parts = n;
    return 1;
}

static void measure(int mesh, const Vertex *vertices, int count) {
    float low[3] = {INFINITY, INFINITY, INFINITY}, high[3] = {-INFINITY, -INFINITY, -INFINITY}, most = 0;
    for (int i = 0; i < count; i++)
        for (int k = 0; k < 3; k++) {
            float x = (&vertices[i].at.x)[k];
            if (x < low[k]) low[k] = x;
            if (x > high[k]) high[k] = x;
        }
    float *centre = meshes[mesh].centre;
    for (int k = 0; k < 3; k++) centre[k] = (low[k] + high[k]) * 0.5f;
    for (int i = 0; i < count; i++) {
        float x = vertices[i].at.x - centre[0], y = vertices[i].at.y - centre[1], z = vertices[i].at.z - centre[2];
        if (x * x + y * y + z * z > most) most = x * x + y * y + z * z;
    }
    meshes[mesh].radius = sqrtf(most);
}

// The ball around a thing where it stands: writes its middle and returns its radius. Bones can reach out, so a
// character counts as twice its size.
static float ball(const Draw *draw, float *at) {
    const float *m = &draw->model.a.x, *c = meshes[draw->mesh].centre;
    float size = 0;
    for (int k = 0; k < 3; k++) at[k] = m[k] * c[0] + m[4 + k] * c[1] + m[8 + k] * c[2] + m[12 + k];
    // The longest stretch, squared: exact for even sizes, and never too small for a skewed matrix.
    for (int a = 0; a < 3; a++) {
        float sum = 0;
        for (int b = 0; b < 3; b++) sum += fabsf(m[a * 4] * m[b * 4] + m[a * 4 + 1] * m[b * 4 + 1] + m[a * 4 + 2] * m[b * 4 + 2]);
        if (sum > size) size = sum;
    }
    return meshes[draw->mesh].radius * sqrtf(size) * (draw->skinned ? 2.0f : 1.001f);
}

// Whether any of the mesh may lie inside the view `clip`.
static int in_view(const engine_space_Mat4 *clip, const Draw *draw) {
    const float *v = &clip->a.x;
    float at[3], radius = ball(draw, at);
    // Each side of the view is the last row of the matrix plus or minus one of the others.
    for (int side = 0; side < 6; side++) {
        float p[4], sign = side & 1 ? -1.0f : 1.0f;
        for (int k = 0; k < 4; k++) p[k] = v[k * 4 + 3] + sign * v[k * 4 + side / 2];
        float gap = p[0] * at[0] + p[1] * at[1] + p[2] * at[2] + p[3];
        if (gap < -radius * sqrtf(p[0] * p[0] + p[1] * p[1] + p[2] * p[2])) return 0;
    }
    return 1;
}

// Fills `vertices` with built-in mesh `id`, or with a model file once those run out.
// Returns the vertex count, 0 when nothing is left, or -1 after writing the reason to `error`.
static int fetch(uint32_t id, Vertex *vertices, ReadAsset read, void *host, char *error, int size) {
    static uint32_t built_in;
    if (id == 0) built_in = 0;
    if (id == built_in) {
        uint32_t count = engine_mesh(id, vertices, MAX_VERTICES);
        if (render_trapped("engine_mesh", error, size)) return -1;
        if (count) { built_in++; return (int)count; }
    }
    char name[64];
#ifdef MARROW_EDITOR
    // The editor learns its models from the level it opens. Its host is the scene.
    uint32_t length = engine_editor_asset(host, id - built_in, (uint8_t *)name, sizeof name - 1);
#else
    uint32_t length = engine_asset(id - built_in, (uint8_t *)name, sizeof name - 1);
#endif
    if (render_trapped("engine_asset", error, size)) return -1;
    if (!length) return 0;
    if (length >= sizeof name) { snprintf(error, size, "the name of model %u is longer than %d letters", (unsigned)(id - built_in), (int)sizeof name - 1); return -1; }
    if (id == MAX_MESHES) { snprintf(error, size, "the game has more than %d models", MAX_MESHES - (int)built_in); return -1; }
    name[length] = 0;
    size_t bytes = 0;
    unsigned char *file = read(host, name, &bytes);
    if (!file) { snprintf(error, size, "missing model %s", name); return -1; }
    int32_t count = engine_model(file, bytes, vertices, MAX_VERTICES);
    int trapped = render_trapped(name, error, size);
    int skinned = 0;
#ifndef MARROW_EDITOR
    // A model with bones brings its clips along. In the editor everything stands still.
    for (int32_t i = 0; i < count && !skinned; i++) skinned = vertices[i].weights.x > 0;
#endif
    if (!trapped && skinned) {
        int32_t poses = engine_rig(file, bytes, &rigs[id], baked + baked_count, MAX_POSES - baked_count);
        trapped = render_trapped(name, error, size);
        if (!trapped && poses < 0) snprintf(error, size, "cannot use the animation in %s (%d)", name, (int)poses);
        trapped |= poses < 0;
        // All models share one store, so the clips move to where theirs begins.
        for (uint32_t i = 0; i < rigs[id].count && !trapped; i++) rigs[id].clips[i].start += (uint32_t)baked_count;
        if (!trapped) baked_count += (size_t)poses;
    }
    if (!trapped && count > 0) trapped = !load_pictures(file, bytes, name, error, size);
    free(file);
    if (trapped) return -1;
    if (count <= 0) { snprintf(error, size, "cannot use model %s (%d)", name, (int)count); return -1; }
#ifdef MARROW_EDITOR
    engine_editor_ready(host, id - built_in, vertices, (size_t)count);
    if (render_trapped("engine_editor_ready", error, size)) return -1;
#endif
    return count;
}

static int open_flat(ReadAsset read, void *host, char *error, int size) {
    if (!(flat_program = link("", FLAT_VERTEX, FLAT_FRAGMENT, error, size))) return 0;
    flat_screen = glGetUniformLocation(flat_program, "screen");
    flat_letters = glGetUniformLocation(flat_program, "letters");
    glGenVertexArrays(1, &flat_array);
    glBindVertexArray(flat_array);
    glGenBuffers(1, &flat_buffer);
    glBindBuffer(GL_ARRAY_BUFFER, flat_buffer);
    const size_t offsets[] = {offsetof(Quad, x), offsetof(Quad, u), offsetof(Quad, color), offsetof(Quad, radius)};
    for (GLuint i = 0; i < 4; i++) {
        glEnableVertexAttribArray(i);
        glVertexAttribPointer(i, i < 3 ? 4 : 3, GL_FLOAT, GL_FALSE, sizeof(Quad), (void *)offsets[i]);
        glVertexAttribDivisor(i, 1);
    }

    char name[64];
    letters = white;
    glyph_count = 0;
    uint32_t length = engine_font_asset((uint8_t *)name, sizeof name - 1), wide = engine_font_size();
    if (render_trapped("engine_font_asset", error, size)) return 0;
    if (!length) return 1; // a game without text
    if (length >= sizeof name) { snprintf(error, size, "the font's name is longer than %d letters", (int)sizeof name - 1); return 0; }
    name[length] = 0;
    size_t bytes = 0, room = (size_t)wide * wide;
    unsigned char *file = read(host, name, &bytes), *pixels = malloc(room);
    int32_t count = file && pixels ? engine_font(file, bytes, glyphs, MAX_GLYPHS, pixels, room) : -2;
    int trapped = render_trapped(name, error, size);
    if (!trapped && count > 0) {
        glyph_count = (size_t)count;
        glGenTextures(1, &letters);
        glBindTexture(GL_TEXTURE_2D, letters);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 1);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_R8, (GLsizei)wide, (GLsizei)wide, 0, GL_RED, GL_UNSIGNED_BYTE, pixels);
        glPixelStorei(GL_UNPACK_ALIGNMENT, 4);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_LINEAR);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    } else if (!trapped) {
        snprintf(error, size, "cannot use font %s (%d)", name, (int)count);
    }
    free(file);
    free(pixels);
    return !trapped && count > 0;
}

static int open_puffs(char *error, int size) {
    if (!(puff_program = link("", PUFF_VERTEX, PUFF_FRAGMENT, error, size))) return 0;
    puff_clip = glGetUniformLocation(puff_program, "clip");
    puff_eye = glGetUniformLocation(puff_program, "eye");
    puff_sky = glGetUniformLocation(puff_program, "sky");
    puff_light = glGetUniformLocation(puff_program, "light");
    puff_haze_end = glGetUniformLocation(puff_program, "haze_end");
    glGenVertexArrays(1, &puff_array);
    glBindVertexArray(puff_array);
    glGenBuffers(1, &puff_buffer);
    glBindBuffer(GL_ARRAY_BUFFER, puff_buffer);
    const size_t offsets[] = {offsetof(Puff, at), offsetof(Puff, color), offsetof(Puff, soft)};
    for (GLuint i = 0; i < 3; i++) {
        glEnableVertexAttribArray(i);
        glVertexAttribPointer(i, i < 2 ? 4 : 2, GL_FLOAT, GL_FALSE, sizeof(Puff), (void *)offsets[i]);
        glVertexAttribDivisor(i, 1);
    }
    return 1;
}

int render_open(ReadAsset read, void *host, char *error, int size) {
    if (!load_gl()) { snprintf(error, size, "this computer has no OpenGL 3.3"); return 0; }
    if (!build(&paint, "", FRAGMENT, error, size) || !build(&paint_cut, "#define CUT\n", FRAGMENT, error, size) ||
        !build(&veil, "#define VEIL\n", FRAGMENT, error, size) || !build(&cast, "", DEPTH_ONLY, error, size) ||
        !build(&cast_cut, "#define CUT\n", DEPTH_ONLY, error, size) || !open_puffs(error, size) || !make_shadow_map(error, size)) return 0;

    Vertex *vertices = malloc(MAX_VERTICES * sizeof *vertices);
    if (!vertices) { snprintf(error, size, "out of memory"); return 0; }
    const unsigned char blank[4] = {255, 255, 255, 255};
    white = make_picture(blank, 1, 1);
    int ok = 1;
    memset(rigs, 0, sizeof rigs);
    baked_count = 0;
    // One round more than there is room for, which must find nothing.
    for (mesh_count = 0; mesh_count <= MAX_MESHES; mesh_count++) {
        int count = fetch(mesh_count, vertices, read, host, error, size);
        if (count < 0) ok = 0;
        if (count > 0 && !make_parts((int)mesh_count, vertices, count, error, size)) ok = 0;
        if (count <= 0 || !ok) break;
        GLuint buffer;
        glGenVertexArrays(1, &meshes[mesh_count].array);
        glBindVertexArray(meshes[mesh_count].array);
        glGenBuffers(1, &buffer);
        glBindBuffer(GL_ARRAY_BUFFER, buffer);
        glBufferData(GL_ARRAY_BUFFER, (GLsizeiptr)(count * sizeof *vertices), vertices, GL_STATIC_DRAW);
        const size_t offsets[] = {offsetof(Vertex, at), offsetof(Vertex, normal), offsetof(Vertex, color),
                                  offsetof(Vertex, bones), offsetof(Vertex, weights), offsetof(Vertex, uv), offsetof(Vertex, alpha), offsetof(Vertex, glow)};
        const GLint lanes[] = {3, 3, 3, 4, 4, 2, 1, 3};
        for (GLuint i = 0; i < 8; i++) {
            glEnableVertexAttribArray(i);
            glVertexAttribPointer(i, lanes[i], GL_FLOAT, GL_FALSE, sizeof *vertices, (void *)offsets[i]);
        }
        meshes[mesh_count].count = count;
        measure((int)mesh_count, vertices, count);
    }
    free(vertices);
    ok = ok && open_flat(read, host, error, size);
    glEnable(GL_DEPTH_TEST);
    glEnable(GL_CULL_FACE);
    glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
    return ok;
}

// Where the eye is, and the light a program of the picture works with. `lamps` are sorted, the nearest to the eye first.
typedef struct {
    const engine_space_Mat4 *clip, *shade;
    const float *eye, *sun, *sun_color, *air, *sky;
    float haze_end;
    const engine_draw_Lamp *lamps;
    uint32_t lit;
} Light;
static const Light *now;

// Hands over the lamps that reach a thing.
static void light_up(const Program *p, const Draw *draw) {
    float at[3], rows[MAX_LAMPS * 12] = {0}, radius = now->lit ? ball(draw, at) : 0;
    int n = 0;
    for (uint32_t i = 0; i < now->lit && n < MAX_LAMPS; i++) {
        const engine_draw_Lamp *l = &now->lamps[i];
        float x = l->at.x - at[0], y = l->at.y - at[1], z = l->at.z - at[2], room = l->reach + radius;
        if (!(l->reach > 0) || !(x * x + y * y + z * z < room * room)) continue;
        memcpy(rows + n * 12, l, 11 * sizeof(float));
        n++;
    }
    glUniform1i(p->lit, n);
    if (n) glUniform4fv(p->lamps, n * 3, rows);
}

// Draws the parts of a mesh that are of these kinds, or only part `one` unless it is negative.
static void draw_parts(const Program *p, const Draw *draw, unsigned kinds, int one) {
    if (!(meshes[draw->mesh].kinds & kinds)) return;
    uint32_t joints = rigs[draw->mesh].joints;
    // A place outside the poses would show rubbish; the model stands still instead.
    int skinned = draw->skinned && joints && draw->skinned - 1 <= MAX_POSED - joints;
    glUniform1f(p->skinned, skinned ? 1.0f : 0.0f);
    if (skinned) {
        float rows[MAX_JOINTS * 12];
        for (uint32_t j = 0; j < joints; j++) {
            const float *m = &posed[draw->skinned - 1 + j].a.x;
            for (int r = 0; r < 3; r++)
                for (int c = 0; c < 4; c++) rows[j * 12 + (uint32_t)(r * 4 + c)] = m[c * 4 + r];
        }
        glUniform4fv(p->joints, (GLsizei)joints * 3, rows);
    }
    glUniformMatrix4fv(p->model, 1, GL_FALSE, &draw->model.a.x);
    glUniform3fv(p->tint, 1, &draw->tint.x);
    glUniform1f(p->fade, draw->alpha < 1 ? draw->alpha : 1);
    glUniform1f(p->glow, draw->glow);
    if (now->shade) light_up(p, draw);
    glBindVertexArray(meshes[draw->mesh].array);
    // Plain shadows need no pictures, so most things are done in one go.
    if (p == &cast && meshes[draw->mesh].kinds == ONLY(SOLID)) { glDrawArrays(GL_TRIANGLES, 0, meshes[draw->mesh].count); return; }
    for (int i = one < 0 ? 0 : one; i < (one < 0 ? meshes[draw->mesh].parts : one + 1); i++) {
        const Part *part = &meshes[draw->mesh].part[i];
        if (!(ONLY(part->kind) & kinds)) continue;
        glUniform1f(p->kind, (float)part->kind);
        glBindTexture(GL_TEXTURE_2D, part->picture);
        glDrawArrays(GL_TRIANGLES, part->first, part->count);
    }
}

static void use(const Program *p, const Light *l) {
    now = l;
    glUseProgram(p->id);
    glUniformMatrix4fv(p->clip, 1, GL_FALSE, &l->clip->a.x);
    glUniform1i(p->picture, 0);
    if (!l->shade) return;
    glUniformMatrix4fv(p->shade, 1, GL_FALSE, &l->shade->a.x);
    glUniform1i(p->shadow, 1);
    glUniform3fv(p->eye, 1, l->eye);
    glUniform3fv(p->sun, 1, l->sun);
    glUniform3fv(p->sky, 1, l->sky);
    glUniform3fv(p->sun_color, 1, l->sun_color);
    glUniform3fv(p->air, 1, l->air);
    glUniform1f(p->haze_end, l->haze_end);
}

// One see-through part, or a whole thing that fades, for which `part` is negative.
typedef struct { const Draw *draw; int part; float gap; } Clear;

static int farther(const void *a, const void *b) {
    float x = ((const Clear *)a)->gap, y = ((const Clear *)b)->gap;
    return (x < y) - (x > y);
}

static void remember(Clear *list, int *n, const Draw *draw, int part, const float *centre, const float *eye) {
    if (*n == MAX_CLEARS) return;
    const float *m = &draw->model.a.x;
    float gap = 0;
    for (int k = 0; k < 3; k++) {
        float d = m[k] * centre[0] + m[4 + k] * centre[1] + m[8 + k] * centre[2] + m[12 + k] - eye[k];
        gap += d * d;
    }
    list[(*n)++] = (Clear){draw, part, gap};
}

static int fades(const Draw *draw) { return !(draw->alpha >= 1); }

// Draws what is solid first, then what is see-through from the farthest to the nearest. With
// `cull` it leaves out what is not in view.
static void draw_all(const Light *l, const Draw *draws, uint32_t count, int cull) {
    static Clear clears[MAX_CLEARS];
    static unsigned char seen[MAX_DRAWS];
    int n = 0;
    unsigned kinds = 0;
    use(&paint, l);
    for (uint32_t i = 0; i < count; i++) {
        const Draw *d = &draws[i];
        seen[i] = !d->hidden && d->mesh < mesh_count && d->alpha != 0 && (!cull || in_view(l->clip, d));
        if (!seen[i]) continue;
        if (fades(d)) { remember(clears, &n, d, -1, meshes[d->mesh].centre, l->eye); continue; }
        kinds |= meshes[d->mesh].kinds;
        draw_parts(&paint, d, ONLY(SOLID), -1);
        if (meshes[d->mesh].kinds & ONLY(CLEAR))
            for (int k = 0; k < meshes[d->mesh].parts; k++)
                if (meshes[d->mesh].part[k].kind == CLEAR) remember(clears, &n, d, k, meshes[d->mesh].part[k].centre, l->eye);
    }
    if (kinds & ONLY(CUT)) {
        use(&paint_cut, l);
        for (uint32_t i = 0; i < count; i++)
            if (seen[i] && !fades(&draws[i])) draw_parts(&paint_cut, &draws[i], ONLY(CUT), -1);
    }
    if (!n) return;
    qsort(clears, (size_t)n, sizeof *clears, farther);
    use(&veil, l);
    glEnable(GL_BLEND);
    glDepthFunc(GL_LEQUAL);
    for (int i = 0; i < n; i++) {
        const Draw *d = clears[i].draw;
        if (clears[i].part < 0) {
            // Depth alone first, so that only the skin nearest to the eye is seen, not the insides.
            glColorMask(GL_FALSE, GL_FALSE, GL_FALSE, GL_FALSE);
            draw_parts(&veil, d, ONLY(SOLID) | ONLY(CUT), -1);
            glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
            draw_parts(&veil, d, ONLY(SOLID) | ONLY(CUT), -1);
        }
        glDepthMask(GL_FALSE);
        draw_parts(&veil, d, ONLY(CLEAR), clears[i].part);
        glDepthMask(GL_TRUE);
    }
    glDepthFunc(GL_LESS);
    glDisable(GL_BLEND);
}

static float sort_eye[3]; // for the two sorts below, which can take no more than two things

static int puff_farther(const void *a, const void *b) {
    const float *p = &((const Puff *)a)->at.x, *q = &((const Puff *)b)->at.x;
    float x = 0, y = 0;
    for (int k = 0; k < 3; k++) {
        x += (p[k] - sort_eye[k]) * (p[k] - sort_eye[k]);
        y += (q[k] - sort_eye[k]) * (q[k] - sort_eye[k]);
    }
    return (x < y) - (x > y);
}

static void draw_puffs(const Light *l, Puff *puffs, uint32_t count) {
    qsort(puffs, count, sizeof *puffs, puff_farther);
    glUseProgram(puff_program);
    glUniformMatrix4fv(puff_clip, 1, GL_FALSE, &l->clip->a.x);
    glUniform3fv(puff_eye, 1, l->eye);
    float light[3];
    for (int k = 0; k < 3; k++) light[k] = l->sun_color[k] * 0.6f + l->air[k] * 0.4f;
    glUniform3fv(puff_light, 1, light);
    glUniform3fv(puff_sky, 1, l->sky);
    glUniform1f(puff_haze_end, l->haze_end);
    glEnable(GL_BLEND);
    glBlendFunc(GL_ONE, GL_ONE_MINUS_SRC_ALPHA);
    glDepthMask(GL_FALSE);
    glBindVertexArray(puff_array);
    glBindBuffer(GL_ARRAY_BUFFER, puff_buffer);
    glBufferData(GL_ARRAY_BUFFER, (GLsizeiptr)(count * sizeof(Puff)), puffs, GL_STREAM_DRAW);
    glDrawArraysInstanced(GL_TRIANGLE_STRIP, 0, 4, (GLsizei)count);
    glDepthMask(GL_TRUE);
    glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);
    glDisable(GL_BLEND);
}

// Models that stand on the interface: no haze, no shadows, and always the same light.
static void draw_front(const View *view, const Draw *draws, uint32_t count) {
    static const engine_space_Mat4 unshaded = {.d = {9, 9, 9, 1}};
    const float sun[3] = {-0.35f, 0.75f, 0.56f}, eye[3] = {0, 0, 1000}, white[3] = {1, 1, 1};
    glDisable(GL_BLEND);
    glEnable(GL_DEPTH_TEST);
    glClear(GL_DEPTH_BUFFER_BIT);
    draw_all(&(Light){&view->front, &unshaded, eye, sun, white, white, white, 1e9f, NULL, 0}, draws, count, 0);
}

static void cast_all(const Program *p, const Light *l, const Draw *draws, uint32_t count, unsigned kind) {
    use(p, l);
    for (uint32_t i = 0; i < count; i++)
        if (draws[i].mesh < mesh_count && meshes[draws[i].mesh].kinds & kind && in_view(l->clip, &draws[i])) draw_parts(p, &draws[i], kind, -1);
}

static int lamp_farther(const void *a, const void *b) {
    const float *p = &((const engine_draw_Lamp *)a)->at.x, *q = &((const engine_draw_Lamp *)b)->at.x;
    float x = 0, y = 0;
    for (int k = 0; k < 3; k++) {
        x += (p[k] - sort_eye[k]) * (p[k] - sort_eye[k]);
        y += (q[k] - sort_eye[k]) * (q[k] - sort_eye[k]);
    }
    return (x > y) - (x < y);
}

int render_frame(State *scene, float dt, int width, int height, char *error, int size) {
    static Draw draws[MAX_DRAWS];
    static Quad quads[MAX_QUADS];
    static Puff puffs[MAX_PUFFS];
    static View view;
    // After a pause, continue from where the scene stopped.
    uint32_t count = engine_frame(scene, dt > 0.1f ? 0.1f : dt, (float)width / (float)height, rigs, MAX_MESHES, baked, baked_count,
                                  glyphs, glyph_count, &view, posed, MAX_POSED, draws, MAX_DRAWS, quads, MAX_QUADS, puffs, MAX_PUFFS);
    if (render_trapped("engine_frame", error, size)) return 0;
    if (count > MAX_DRAWS) count = MAX_DRAWS;
    if (view.quads > MAX_QUADS) view.quads = MAX_QUADS;
    if (view.puffs > MAX_PUFFS) view.puffs = MAX_PUFFS;
    uint32_t fronts = view.fronts < count ? view.fronts : count;
    count -= fronts;

    // First pass: what the sun sees. The slope offset hides the map's own steps.
    glDisable(GL_BLEND);
    glEnable(GL_DEPTH_TEST);
    glDepthMask(GL_TRUE);
    glBindFramebuffer(GL_FRAMEBUFFER, shadow_target);
    glViewport(0, 0, shadow_size, shadow_size);
    glClear(GL_DEPTH_BUFFER_BIT);
    glEnable(GL_POLYGON_OFFSET_FILL);
    glPolygonOffset(1.5f, 2.0f);
    const Light sun = {.clip = &view.shade}; // no more than a view
    glActiveTexture(GL_TEXTURE0);
    cast_all(&cast, &sun, draws, count, ONLY(SOLID));
    cast_all(&cast_cut, &sun, draws, count, ONLY(CUT));
    glDisable(GL_POLYGON_OFFSET_FILL);

    // Second pass: the picture.
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glViewport(0, 0, width, height);
    glClearColor(view.sky.x, view.sky.y, view.sky.z, 1);
    glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
    glActiveTexture(GL_TEXTURE1);
    glBindTexture(GL_TEXTURE_2D, shadow_map);
    glActiveTexture(GL_TEXTURE0);
    memcpy(sort_eye, &view.eye.x, sizeof sort_eye);
    const uint32_t room = (uint32_t)(sizeof view.lamps / sizeof *view.lamps), lit = view.lit < room ? view.lit : room;
    qsort(view.lamps, lit, sizeof *view.lamps, lamp_farther);
    const Light eye = {&view.clip, &view.shade, &view.eye.x, &view.light.x, &view.sunlight.x, &view.air.x, &view.sky.x, view.haze, view.lamps, lit};
    draw_all(&eye, draws, count, 1);
    // Over glass and water. So a window does not colour the smoke behind it, which hardly shows.
    if (view.puffs) draw_puffs(&eye, puffs, view.puffs);

    // Third pass: the interface, in the order the scene wrote it.
    if (view.quads) {
        glEnable(GL_BLEND);
        glDisable(GL_DEPTH_TEST);
        glDisable(GL_CULL_FACE);
        glUseProgram(flat_program);
        glUniform2f(flat_screen, (float)width, (float)height);
        glUniform1i(flat_letters, 0);
        glBindTexture(GL_TEXTURE_2D, letters);
        glBindVertexArray(flat_array);
        glBindBuffer(GL_ARRAY_BUFFER, flat_buffer);
        glBufferData(GL_ARRAY_BUFFER, (GLsizeiptr)(view.quads * sizeof(Quad)), quads, GL_STREAM_DRAW);
        glDrawArraysInstanced(GL_TRIANGLE_STRIP, 0, 4, (GLsizei)view.quads);
        glEnable(GL_CULL_FACE);
    }
    if (fronts) draw_front(&view, draws + count, fronts);
    return 1;
}
