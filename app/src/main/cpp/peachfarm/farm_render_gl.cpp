// OpenGL ES 渲染 + GL 相关 C API。由 fix36 Kotlin 渲染器等价移植。
// fix40 品红屏修复：
//  1) 着色器 varying 精度跨阶段统一 highp（旧版顶点默认 highp、片段
//     mediump，Mali 等严格驱动 link 直接失败且旧代码不查状态，三个
//     program 全废、场景一像素不画）；
//  2) 编译/链接状态全查 + 日志，主 program 失败降级简单顶点色着色器
//     （无光照/阴影/雾也要把场景画出来），天空/阴影失败各自关掉；
//  3) 上下文实际版本探测：ES3 走 VAO+阴影贴图，ES2 走 GLSL ES 1.00
//     着色器+每帧绑属性、无阴影（宿主 EGL 层 ES3 建上下文失败回退 ES2）；
//  4) 每帧最先清天空色+状态卫生（关 scissor/colorMask/depthMask），
//     后续任何一步失败呈现的都是天空而不是未初始化帧缓冲（品红）；
//  5) 阴影采样纹理恒完整（ES2/阴影关时绑 1x1 哑纹理），避免不完整
//     纹理在部分驱动上采样出品红。
#include "farm_render_gl.h"

#if defined(__ANDROID__)
#include <GLES3/gl3.h>
#include <android/log.h>
#include <EGL/egl.h>
#else
#include <GLES3/gl3.h>
#endif

#include <algorithm>
#include <cmath>
#include <cstdarg>
#include <cstdio>
#include <cstring>

namespace peachfarm {
namespace {

void pfLog(const char* fmt, ...) {
    char buf[1024];
    va_list ap;
    va_start(ap, fmt);
    std::vsnprintf(buf, sizeof(buf), fmt, ap);
    va_end(ap);
#if defined(__ANDROID__)
    __android_log_print(ANDROID_LOG_INFO, "PeachFarmGL", "%s", buf);
#else
    std::fprintf(stderr, "[PeachFarmGL] %s\n", buf);
#endif
}

// ES3-only 入口经函数指针调用：Android 链接 GLESv2+EGL（ES2-only 设备
// 没有 libGLESv3.so，直接链接会在 loadLibrary 阶段就失败），ES3 入口
// 运行时 eglGetProcAddress 解析；iOS 等平台直接用系统 ES3 函数。
typedef void (*PFN_GenVertexArrays)(GLsizei, GLuint*);
typedef void (*PFN_BindVertexArray)(GLuint);
typedef void (*PFN_DrawBuffers)(GLsizei, const GLenum*);
typedef void (*PFN_ReadBuffer)(GLenum);
PFN_GenVertexArrays pfGenVertexArrays = nullptr;
PFN_BindVertexArray pfBindVertexArray = nullptr;
PFN_DrawBuffers pfDrawBuffers = nullptr;
PFN_ReadBuffer pfReadBuffer = nullptr;

bool resolveEs3Entries() {
#if defined(__ANDROID__)
    pfGenVertexArrays = reinterpret_cast<PFN_GenVertexArrays>(
        eglGetProcAddress("glGenVertexArrays"));
    pfBindVertexArray = reinterpret_cast<PFN_BindVertexArray>(
        eglGetProcAddress("glBindVertexArray"));
    pfDrawBuffers =
        reinterpret_cast<PFN_DrawBuffers>(eglGetProcAddress("glDrawBuffers"));
    pfReadBuffer =
        reinterpret_cast<PFN_ReadBuffer>(eglGetProcAddress("glReadBuffer"));
#else
    pfGenVertexArrays = &glGenVertexArrays;
    pfBindVertexArray = &glBindVertexArray;
    pfDrawBuffers = &glDrawBuffers;
    pfReadBuffer = &glReadBuffer;
#endif
    return pfGenVertexArrays && pfBindVertexArray && pfDrawBuffers &&
           pfReadBuffer;
}

// ---------------- 着色器：ES3（GLSL ES 3.00） ----------------
// 精度：顶点/片段统一 highp，varying 跨阶段精度一致（fix40 根因修复）。
const char* kVertSrc3 = R"(#version 300 es
precision highp float;
layout(location = 0) in vec3 aPos;
layout(location = 1) in vec3 aNormal;
layout(location = 2) in vec4 aColor;
uniform mat4 uVP;
uniform mat4 uLightVP;
out vec3 vNormal;
out vec4 vColor;
out vec3 vWorld;
out vec4 vLightPos;
void main() {
  vNormal = aNormal; vColor = aColor; vWorld = aPos;
  vLightPos = uLightVP * vec4(aPos, 1.0);
  gl_Position = uVP * vec4(aPos, 1.0);
}
)";

const char* kFragSrc3 = R"(#version 300 es
precision highp float;
in vec3 vNormal;
in vec4 vColor;
in vec3 vWorld;
in vec4 vLightPos;
uniform vec3 uSunDir;
uniform vec3 uSunColor;
uniform vec3 uAmbient;
uniform vec3 uFogColor;
uniform vec3 uCamPos;
uniform float uEmissive;
uniform sampler2D uShadow;
uniform float uShadowOn;
out vec4 fragColor;
float shadowFactor() {
  if (uShadowOn < 0.5) return 1.0;
  vec3 p = vLightPos.xyz / vLightPos.w * 0.5 + 0.5;
  if (p.x < 0.0 || p.x > 1.0 || p.y < 0.0 || p.y > 1.0 || p.z > 1.0) return 1.0;
  float bias = 0.0018;
  float sum = 0.0;
  float texel = 1.0 / 1024.0;
  for (int dx = -1; dx <= 1; dx++)
    for (int dy = -1; dy <= 1; dy++) {
      float d = texture(uShadow, p.xy + vec2(float(dx), float(dy)) * texel).r;
      sum += (p.z - bias > d) ? 0.0 : 1.0;
    }
  return sum / 9.0;
}
void main() {
  vec3 n = normalize(vNormal);
  float diff = max(dot(n, normalize(uSunDir)), 0.0);
  vec3 lit = vColor.rgb * (uAmbient + uSunColor * diff * shadowFactor());
  vec3 col = mix(lit, vColor.rgb, uEmissive);
  float fog = smoothstep(55.0, 130.0, length(uCamPos - vWorld));
  col = mix(col, uFogColor, fog * (1.0 - uEmissive));
  fragColor = vec4(col, vColor.a);
}
)";

const char* kDepthVert3 = R"(#version 300 es
precision highp float;
layout(location = 0) in vec3 aPos;
uniform mat4 uVP;
void main() { gl_Position = uVP * vec4(aPos, 1.0); }
)";

// 深度片段显式声明 out 并写值：空 main 在部分驱动上 link 失败。
const char* kDepthFrag3 = R"(#version 300 es
precision highp float;
out vec4 fragColor;
void main() { fragColor = vec4(1.0); }
)";

const char* kSkyVert3 = R"(#version 300 es
precision highp float;
layout(location = 0) in vec2 aPos;
out vec2 vUv;
void main() { vUv = aPos * 0.5 + 0.5; gl_Position = vec4(aPos, 0.999, 1.0); }
)";

const char* kSkyFrag3 = R"(#version 300 es
precision highp float;
in vec2 vUv;
uniform vec3 uTop;
uniform vec3 uHorizon;
out vec4 fragColor;
void main() { fragColor = vec4(mix(uHorizon, uTop, pow(vUv.y, 1.4)), 1.0); }
)";

// 降级简单着色器（主 program 失败时）：纯顶点色，无光照/阴影/雾。
const char* kSimpleVert3 = R"(#version 300 es
precision highp float;
layout(location = 0) in vec3 aPos;
layout(location = 2) in vec4 aColor;
uniform mat4 uVP;
out vec4 vColor;
void main() { vColor = aColor; gl_Position = uVP * vec4(aPos, 1.0); }
)";
const char* kSimpleFrag3 = R"(#version 300 es
precision highp float;
in vec4 vColor;
out vec4 fragColor;
void main() { fragColor = vColor; }
)";

// ---------------- 着色器：ES2（GLSL ES 1.00） ----------------
// 无 layout/VAO/阴影贴图；属性位置由 glBindAttribLocation 固定
// aPos=0/aNormal=1/aColor=2，与 ES3 的 layout 一致，网格数据共用。
const char* kVertSrc2 = R"(
precision highp float;
attribute vec3 aPos;
attribute vec3 aNormal;
attribute vec4 aColor;
uniform mat4 uVP;
uniform mat4 uLightVP;
varying vec3 vNormal;
varying vec4 vColor;
varying vec3 vWorld;
varying vec4 vLightPos;
void main() {
  vNormal = aNormal; vColor = aColor; vWorld = aPos;
  vLightPos = uLightVP * vec4(aPos, 1.0);
  gl_Position = uVP * vec4(aPos, 1.0);
}
)";

const char* kFragSrc2 = R"(
precision highp float;
varying vec3 vNormal;
varying vec4 vColor;
varying vec3 vWorld;
varying vec4 vLightPos;
uniform vec3 uSunDir;
uniform vec3 uSunColor;
uniform vec3 uAmbient;
uniform vec3 uFogColor;
uniform vec3 uCamPos;
uniform float uEmissive;
uniform sampler2D uShadow;
uniform float uShadowOn;
void main() {
  vec3 n = normalize(vNormal);
  float diff = max(dot(n, normalize(uSunDir)), 0.0);
  vec3 lit = vColor.rgb * (uAmbient + uSunColor * diff);
  vec3 col = mix(lit, vColor.rgb, uEmissive);
  float fog = smoothstep(55.0, 130.0, length(uCamPos - vWorld));
  col = mix(col, uFogColor, fog * (1.0 - uEmissive));
  gl_FragColor = vec4(col, vColor.a);
}
)";

const char* kSkyVert2 = R"(
precision highp float;
attribute vec2 aPos;
varying vec2 vUv;
void main() { vUv = aPos * 0.5 + 0.5; gl_Position = vec4(aPos, 0.999, 1.0); }
)";

const char* kSkyFrag2 = R"(
precision highp float;
varying vec2 vUv;
uniform vec3 uTop;
uniform vec3 uHorizon;
void main() {
  gl_FragColor = vec4(mix(uHorizon, uTop, pow(vUv.y, 1.4)), 1.0);
}
)";

const char* kSimpleVert2 = R"(
precision highp float;
attribute vec3 aPos;
attribute vec4 aColor;
uniform mat4 uVP;
varying vec4 vColor;
void main() { vColor = aColor; gl_Position = uVP * vec4(aPos, 1.0); }
)";
const char* kSimpleFrag2 = R"(
precision highp float;
varying vec4 vColor;
void main() { gl_FragColor = vColor; }
)";

GLuint compileShader(GLenum type, const char* src, const char* tag) {
    GLuint id = glCreateShader(type);
    if (!id) {
        pfLog("glCreateShader failed tag=%s err=0x%x", tag, glGetError());
        return 0;
    }
    glShaderSource(id, 1, &src, nullptr);
    glCompileShader(id);
    GLint ok = GL_FALSE;
    glGetShaderiv(id, GL_COMPILE_STATUS, &ok);
    if (ok != GL_TRUE) {
        char log[1024] = {0};
        glGetShaderInfoLog(id, sizeof(log) - 1, nullptr, log);
        pfLog("shader compile FAILED tag=%s type=0x%x log=%s", tag, type, log);
        glDeleteShader(id);
        return 0;
    }
    return id;
}

// 返回 0 = 构建失败（调用方走降级）；es2 时先绑属性位置再 link。
GLuint buildProgram(const char* vert, const char* frag, bool es3,
                    const char* tag) {
    GLuint vs = compileShader(GL_VERTEX_SHADER, vert, tag);
    GLuint fs = compileShader(GL_FRAGMENT_SHADER, frag, tag);
    if (!vs || !fs) {
        if (vs) glDeleteShader(vs);
        if (fs) glDeleteShader(fs);
        return 0;
    }
    GLuint id = glCreateProgram();
    if (!id) {
        pfLog("glCreateProgram failed tag=%s err=0x%x", tag, glGetError());
        glDeleteShader(vs);
        glDeleteShader(fs);
        return 0;
    }
    glAttachShader(id, vs);
    glAttachShader(id, fs);
    if (!es3) {
        glBindAttribLocation(id, 0, "aPos");
        glBindAttribLocation(id, 1, "aNormal");
        glBindAttribLocation(id, 2, "aColor");
    }
    glLinkProgram(id);
    GLint ok = GL_FALSE;
    glGetProgramiv(id, GL_LINK_STATUS, &ok);
    glDeleteShader(vs);
    glDeleteShader(fs);
    if (ok != GL_TRUE) {
        char log[1024] = {0};
        glGetProgramInfoLog(id, sizeof(log) - 1, nullptr, log);
        pfLog("program link FAILED tag=%s log=%s", tag, log);
        glDeleteProgram(id);
        return 0;
    }
    pfLog("program ok tag=%s id=%u", tag, id);
    return id;
}

void setMeshAttribs() {
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(0, 3, GL_FLOAT, GL_FALSE, 40, nullptr);
    glEnableVertexAttribArray(1);
    glVertexAttribPointer(1, 3, GL_FLOAT, GL_FALSE, 40,
                          reinterpret_cast<const void*>(12));
    glEnableVertexAttribArray(2);
    glVertexAttribPointer(2, 4, GL_FLOAT, GL_FALSE, 40,
                          reinterpret_cast<const void*>(24));
}
void makeMeshVao(GLuint& vao, GLuint& vbo, bool es3) {
    vao = 0;
    glGenBuffers(1, &vbo);
    if (es3 && pfGenVertexArrays) {
        pfGenVertexArrays(1, &vao);
        pfBindVertexArray(vao);
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        setMeshAttribs();
        pfBindVertexArray(0);
    }
}
// 绑网格：ES3 用 VAO（属性已记录）；ES2/无 VAO 每帧重绑属性指针。
void bindMesh(GLuint vao, GLuint vbo) {
    if (vao && pfBindVertexArray) {
        pfBindVertexArray(vao);
    } else {
        if (pfBindVertexArray) pfBindVertexArray(0);
        glBindBuffer(GL_ARRAY_BUFFER, vbo);
        setMeshAttribs();
    }
}
void unbindMesh() {
    if (pfBindVertexArray) pfBindVertexArray(0);
    glBindBuffer(GL_ARRAY_BUFFER, 0);
}
void uploadMesh(GLuint vao, GLuint vbo, const MeshBuilder& builder,
                bool dynamic) {
    bindMesh(vao, vbo);
    glBindBuffer(GL_ARRAY_BUFFER, vbo);
    glBufferData(GL_ARRAY_BUFFER,
                 static_cast<GLsizeiptr>(builder.data.size() * sizeof(float)),
                 builder.data.empty() ? nullptr : builder.data.data(),
                 dynamic ? GL_DYNAMIC_DRAW : GL_STATIC_DRAW);
    unbindMesh();
}

// 列主序矩阵（与 Android Matrix 同约定）
void perspective(float out[16], float fovyDeg, float aspect, float nearZ,
                 float farZ) {
    std::memset(out, 0, 16 * sizeof(float));
    float f = 1.0f / std::tan(fovyDeg * 3.14159265f / 360.0f);
    out[0] = f / aspect;
    out[5] = f;
    out[10] = (farZ + nearZ) / (nearZ - farZ);
    out[11] = -1.0f;
    out[14] = 2.0f * farZ * nearZ / (nearZ - farZ);
}
void ortho(float out[16], float l, float r, float b, float t, float n,
           float f) {
    std::memset(out, 0, 16 * sizeof(float));
    out[0] = 2.0f / (r - l);
    out[5] = 2.0f / (t - b);
    out[10] = -2.0f / (f - n);
    out[12] = -(r + l) / (r - l);
    out[13] = -(t + b) / (t - b);
    out[14] = -(f + n) / (f - n);
    out[15] = 1.0f;
}
void lookAt(float out[16], float ex, float ey, float ez, float cx, float cy,
            float cz) {
    float zx = ex - cx, zy = ey - cy, zz = ez - cz;
    float zl = std::max(std::sqrt(zx * zx + zy * zy + zz * zz), 1e-6f);
    zx /= zl; zy /= zl; zz /= zl;
    float xx = zz, xy = 0.0f, xz = -zx;
    float xl = std::max(std::sqrt(xx * xx + xz * xz), 1e-6f);
    xx /= xl; xz /= xl;
    float yx = zy * xz - zz * xy;
    float yy = zz * xx - zx * xz;
    float yz = zx * xy - zy * xx;
    out[0] = xx; out[1] = yx; out[2] = zx; out[3] = 0;
    out[4] = xy; out[5] = yy; out[6] = zy; out[7] = 0;
    out[8] = xz; out[9] = yz; out[10] = zz; out[11] = 0;
    out[12] = -(xx * ex + xy * ey + xz * ez);
    out[13] = -(yx * ex + yy * ey + yz * ez);
    out[14] = -(zx * ex + zy * ey + zz * ez);
    out[15] = 1.0f;
}
void multiply(float out[16], const float a[16], const float b[16]) {
    float r[16];
    for (int col = 0; col < 4; col++)
        for (int row = 0; row < 4; row++) {
            float sum = 0;
            for (int k = 0; k < 4; k++) sum += a[k * 4 + row] * b[col * 4 + k];
            r[col * 4 + row] = sum;
        }
    std::memcpy(out, r, sizeof(r));
}
float clampf(float v, float lo, float hi) {
    return std::max(lo, std::min(hi, v));
}
void checkGlError(const char* stage) {
    GLenum err = glGetError();
    if (err != GL_NO_ERROR) pfLog("GL error stage=%s err=0x%x", stage, err);
}

}  // namespace

void FarmRenderer::surfaceCreated(uint32_t taColorArgb) {
    taColor_ = rgb(taColorArgb & 0xFFFFFF);
    // 上下文实际版本探测（宿主可能 ES3 建失败回退 ES2）。
    const char* version =
        reinterpret_cast<const char*>(glGetString(GL_VERSION));
    const char* renderer =
        reinterpret_cast<const char*>(glGetString(GL_RENDERER));
    es3_ = version && std::strstr(version, "OpenGL ES 3") != nullptr;
    bool entriesOk = es3_ && resolveEs3Entries();
    if (es3_ && !entriesOk) {
        pfLog("ES3 context but VAO entries unresolved, degrading to ES2 path");
        es3_ = false;
    }
    pfLog("surfaceCreated version=%s renderer=%s es3=%d",
          version ? version : "?", renderer ? renderer : "?", es3_ ? 1 : 0);
    while (glGetError() != GL_NO_ERROR) {
    }

    mainProg_ = Program{};
    depthProg_ = Program{};
    skyProg_ = Program{};
    mainFallback_ = false;
    mainProg_.id = buildProgram(es3_ ? kVertSrc3 : kVertSrc2,
                                es3_ ? kFragSrc3 : kFragSrc2, es3_, "main");
    if (!mainProg_.id) {
        // 降级简单顶点色着色器：无光照/阴影/雾也要画出场景。
        mainProg_.id = buildProgram(es3_ ? kSimpleVert3 : kSimpleVert2,
                                    es3_ ? kSimpleFrag3 : kSimpleFrag2, es3_,
                                    "main-simple");
        mainFallback_ = mainProg_.id != 0;
        pfLog("main program fallback simple=%d", mainFallback_ ? 1 : 0);
    }
    skyProg_.id = buildProgram(es3_ ? kSkyVert3 : kSkyVert2,
                               es3_ ? kSkyFrag3 : kSkyFrag2, es3_, "sky");
    depthProg_.id =
        es3_ ? buildProgram(kDepthVert3, kDepthFrag3, true, "depth") : 0;
    auto loc = [](GLuint prog, const char* name) {
        return prog ? glGetUniformLocation(prog, name) : -1;
    };
    mainProg_.uVP = loc(mainProg_.id, "uVP");
    mainProg_.uLightVP = loc(mainProg_.id, "uLightVP");
    mainProg_.uSunDir = loc(mainProg_.id, "uSunDir");
    mainProg_.uSunColor = loc(mainProg_.id, "uSunColor");
    mainProg_.uAmbient = loc(mainProg_.id, "uAmbient");
    mainProg_.uFogColor = loc(mainProg_.id, "uFogColor");
    mainProg_.uCamPos = loc(mainProg_.id, "uCamPos");
    mainProg_.uEmissive = loc(mainProg_.id, "uEmissive");
    mainProg_.uShadow = loc(mainProg_.id, "uShadow");
    mainProg_.uShadowOn = loc(mainProg_.id, "uShadowOn");
    depthProg_.uVP = loc(depthProg_.id, "uVP");
    skyProg_.uTop = loc(skyProg_.id, "uTop");
    skyProg_.uHorizon = loc(skyProg_.id, "uHorizon");

    makeMeshVao(staticVao_, staticVbo_, es3_);
    makeMeshVao(dynamicVao_, dynamicVbo_, es3_);
    makeMeshVao(emissiveVao_, emissiveVbo_, es3_);
    skyVao_ = 0;
    glGenBuffers(1, &skyVbo_);
    if (es3_ && pfGenVertexArrays) {
        pfGenVertexArrays(1, &skyVao_);
        pfBindVertexArray(skyVao_);
    }
    glBindBuffer(GL_ARRAY_BUFFER, skyVbo_);
    const float quad[8] = {-1, -1, 1, -1, -1, 1, 1, 1};
    glBufferData(GL_ARRAY_BUFFER, sizeof(quad), quad, GL_STATIC_DRAW);
    glEnableVertexAttribArray(0);
    glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, nullptr);
    unbindMesh();

    // 1x1 哑纹理：阴影关/ES2 时绑它，保证 uShadow 采样恒完整。
    glGenTextures(1, &dummyTex_);
    glBindTexture(GL_TEXTURE_2D, dummyTex_);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
    glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
    const unsigned char white[4] = {255, 255, 255, 255};
    glTexImage2D(GL_TEXTURE_2D, 0, GL_RGBA, 1, 1, 0, GL_RGBA,
                 GL_UNSIGNED_BYTE, white);

    // 阴影贴图 FBO（仅 ES3：深度纹理，PCF 手工采样）。
    shadowReady_ = false;
    shadowFbo_ = 0;
    shadowTex_ = 0;
    if (es3_ && depthProg_.id) {
        glGenTextures(1, &shadowTex_);
        glBindTexture(GL_TEXTURE_2D, shadowTex_);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MIN_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_MAG_FILTER, GL_NEAREST);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_S, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_WRAP_T, GL_CLAMP_TO_EDGE);
        glTexParameteri(GL_TEXTURE_2D, GL_TEXTURE_COMPARE_MODE, GL_NONE);
        glTexImage2D(GL_TEXTURE_2D, 0, GL_DEPTH_COMPONENT24, 1024, 1024, 0,
                     GL_DEPTH_COMPONENT, GL_UNSIGNED_INT, nullptr);
        glGenFramebuffers(1, &shadowFbo_);
        glBindFramebuffer(GL_FRAMEBUFFER, shadowFbo_);
        glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT,
                               GL_TEXTURE_2D, shadowTex_, 0);
        const GLenum noColor = GL_NONE;
        pfDrawBuffers(1, &noColor);
        pfReadBuffer(GL_NONE);
        GLenum status = glCheckFramebufferStatus(GL_FRAMEBUFFER);
        shadowReady_ = status == GL_FRAMEBUFFER_COMPLETE;
        pfLog("shadow fbo status=0x%x ready=%d", status,
              shadowReady_ ? 1 : 0);
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
    }
    staticCount_ = 0;  // 上下文重建：静态网格下帧重新上传
    frameCount_ = 0;
    ready_ = mainProg_.id != 0;
    checkGlError("surfaceCreated");
    pfLog("surfaceCreated done ready=%d shadow=%d fallback=%d",
          ready_ ? 1 : 0, shadowReady_ ? 1 : 0, mainFallback_ ? 1 : 0);
}

void FarmRenderer::surfaceChanged(int width, int height) {
    if (width <= 0 || height <= 0) {
        pfLog("surfaceChanged ignored size=%dx%d (keep %dx%d)", width, height,
              width_, height_);
        return;
    }
    width_ = width;
    height_ = height;
    pfLog("surfaceChanged size=%dx%d", width_, height_);
}

void FarmRenderer::adaptQuality(float dt, PfHud& hud) {
    frameEmaMs_ = frameEmaMs_ * 0.95f + dt * 1000.0f * 0.05f;
    qualityTimer_ += dt;
    hud.qualityChanged = 0;
    if (qualityTimer_ < 2.5f) return;
    qualityTimer_ = 0;
    const float scales[3] = {1.0f, 0.85f, 0.7f};
    if (frameEmaMs_ > 24.0f && qualityTier_ < 2) {
        qualityTier_++;
        hud.qualityScale = scales[qualityTier_];
        hud.qualityChanged = 1;
    } else if (frameEmaMs_ < 13.0f && qualityTier_ > 0) {
        qualityTier_--;
        hud.qualityScale = scales[qualityTier_];
        hud.qualityChanged = 1;
    }
}

bool FarmRenderer::drawFrame(FarmGame& game, float dtRaw, float joyX,
                             float joyY, float camYaw, float camPitch,
                             bool firstPerson, PfHud& hud) {
    float dt = clampf(dtRaw, 0.001f, 0.05f);
    elapsed_ += dt;
    frameCount_++;

    SunState sun = sunStateForHour(game.hour);

    // 每帧最先清天空色：后续几何/上传/绘制任何一步失败，呈现的都是
    // 天空而不是未初始化帧缓冲（部分驱动为品红）。状态卫生一并做。
    glBindFramebuffer(GL_FRAMEBUFFER, 0);
    glViewport(0, 0, width_, height_);
    glDisable(GL_SCISSOR_TEST);
    glColorMask(GL_TRUE, GL_TRUE, GL_TRUE, GL_TRUE);
    glDepthMask(GL_TRUE);
    glClearColor(sun.horizon[0], sun.horizon[1], sun.horizon[2], 1.0f);
    glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);

    // 摇杆（屏幕方向）-> 世界方向（按相机偏航）
    float fwdX = std::sin(camYaw), fwdZ = -std::cos(camYaw);
    float rightX = std::cos(camYaw), rightZ = std::sin(camYaw);
    float moveX = rightX * joyX + fwdX * (-joyY);
    float moveZ = rightZ * joyX + fwdZ * (-joyY);
    bool enteredNear = game.update(dt, moveX, moveZ);

    if (hud.qualityScale == 0) hud.qualityScale = 1.0f;
    adaptQuality(dt, hud);

    // 静态场景只构建一次（上下文重建后 staticBuilder 仍在，重新上传）
    if (staticBuilder_.data.empty()) buildStaticScene(staticBuilder_, game);
    if (ready_ && staticCount_ == 0) {
        uploadMesh(staticVao_, staticVbo_, staticBuilder_, false);
        staticCount_ = staticBuilder_.vertexCount();
        pfLog("static mesh uploaded vertices=%zu", staticCount_);
    }
    buildDynamicScene(dynamicBuilder_, emissiveBuilder_, game, sun, elapsed_,
                      firstPerson, taColor_);

    // 相机：斜45度 / 第一人称（横屏宽高比自适应）
    float cam[6];
    if (firstPerson) {
        float eyeY = game.playerSitting ? 1.25f : 1.62f;
        float pitch = clampf(camPitch, -1.1f, 1.1f);
        cam[0] = game.playerX; cam[1] = eyeY; cam[2] = game.playerZ;
        cam[3] = game.playerX + std::sin(camYaw) * std::cos(pitch) * 6.0f;
        cam[4] = eyeY + std::sin(pitch) * 6.0f;
        cam[5] = game.playerZ - std::cos(camYaw) * std::cos(pitch) * 6.0f;
    } else {
        float dist = 25.0f, pitch = 0.785f;  // 斜45度
        cam[0] = game.playerX - std::sin(camYaw) * std::cos(pitch) * dist;
        cam[1] = std::sin(pitch) * dist + 1.2f;
        cam[2] = game.playerZ + std::cos(camYaw) * std::cos(pitch) * dist;
        cam[3] = game.playerX; cam[4] = 1.2f; cam[5] = game.playerZ;
    }
    float proj[16], view[16], vp[16], lightVp[16];
    perspective(proj, firstPerson ? 68.0f : 46.0f,
                static_cast<float>(width_) / static_cast<float>(height_),
                0.1f, 220.0f);
    lookAt(view, cam[0], cam[1], cam[2], cam[3], cam[4], cam[5]);
    multiply(vp, proj, view);

    // TA 头顶气泡投影（宿主原生气泡跟随此比例坐标）
    hud.coins = game.coins;
    hud.day = game.day;
    hud.hour = game.hour;
    hud.toastSeq = game.toastSeq;
    hud.nearTa = game.nearTa ? 1 : 0;
    hud.bubbleVisible = 0;
    hud.bubbleX = 0.5f;
    hud.bubbleY = 0.3f;
    if (game.bubbleActive(nowMsSteady())) {
        float head[4] = {game.taX, 2.25f, game.taZ, 1.0f};
        float clip[4];
        for (int row = 0; row < 4; row++)
            clip[row] = vp[row] * head[0] + vp[4 + row] * head[1] +
                        vp[8 + row] * head[2] + vp[12 + row] * head[3];
        if (clip[3] > 0.1f) {
            float bx = clip[0] / clip[3] * 0.5f + 0.5f;
            float by = 0.5f - clip[1] / clip[3] * 0.5f;
            hud.bubbleX = bx;
            hud.bubbleY = by;
            hud.bubbleVisible =
                (bx >= -0.1f && bx <= 1.1f && by >= -0.1f && by <= 1.1f)
                    ? 1
                    : 0;
        }
    }

    if (!ready_) {
        // 主+降级着色器全失败：已清天空色，HUD 照常，不露品红。
        if (frameCount_ % 300 == 1)
            pfLog("drawFrame skipped: no usable main program");
        return enteredNear;
    }

    uploadMesh(dynamicVao_, dynamicVbo_, dynamicBuilder_, true);
    uploadMesh(emissiveVao_, emissiveVbo_, emissiveBuilder_, true);

    // 阴影贴图（仅 ES3 且 FBO 完整且非降级着色器）
    bool shadowOn = shadowReady_ && !mainFallback_ && sun.elevation > 0.03f;
    if (shadowOn) {
        float lightProj[16], lightView[16];
        ortho(lightProj, -34, 34, -34, 34, 1, 120);
        lookAt(lightView, game.playerX + sun.dir[0] * 55, sun.dir[1] * 55,
               game.playerZ + sun.dir[2] * 55, game.playerX, 0,
               game.playerZ);
        multiply(lightVp, lightProj, lightView);
        glBindFramebuffer(GL_FRAMEBUFFER, shadowFbo_);
        glViewport(0, 0, 1024, 1024);
        glClear(GL_DEPTH_BUFFER_BIT);
        glEnable(GL_DEPTH_TEST);
        glDepthMask(GL_TRUE);
        glUseProgram(depthProg_.id);
        glUniformMatrix4fv(depthProg_.uVP, 1, GL_FALSE, lightVp);
        bindMesh(staticVao_, staticVbo_);
        glDrawArrays(GL_TRIANGLES, 0, static_cast<GLsizei>(staticCount_));
        bindMesh(dynamicVao_, dynamicVbo_);
        glDrawArrays(GL_TRIANGLES, 0,
                     static_cast<GLsizei>(dynamicBuilder_.vertexCount()));
        unbindMesh();
        glBindFramebuffer(GL_FRAMEBUFFER, 0);
        // 阴影 pass 改过 viewport，回到窗口并重清（颜色+深度）。
        glViewport(0, 0, width_, height_);
        glClearColor(sun.horizon[0], sun.horizon[1], sun.horizon[2], 1.0f);
        glClear(GL_COLOR_BUFFER_BIT | GL_DEPTH_BUFFER_BIT);
    } else {
        std::memset(lightVp, 0, sizeof(lightVp));
        lightVp[0] = lightVp[5] = lightVp[10] = lightVp[15] = 1.0f;
    }

    // 天空渐变（program 失败则只剩清屏天空色，同样不是品红）
    if (skyProg_.id) {
        glDisable(GL_DEPTH_TEST);
        glDepthMask(GL_FALSE);
        glDisable(GL_BLEND);
        glUseProgram(skyProg_.id);
        glUniform3fv(skyProg_.uTop, 1, sun.skyTop);
        glUniform3fv(skyProg_.uHorizon, 1, sun.horizon);
        if (skyVao_ && pfBindVertexArray) {
            pfBindVertexArray(skyVao_);
        } else {
            if (pfBindVertexArray) pfBindVertexArray(0);
            glBindBuffer(GL_ARRAY_BUFFER, skyVbo_);
            glEnableVertexAttribArray(0);
            glVertexAttribPointer(0, 2, GL_FLOAT, GL_FALSE, 0, nullptr);
        }
        glDrawArrays(GL_TRIANGLE_STRIP, 0, 4);
        unbindMesh();
        glDepthMask(GL_TRUE);
    }
    glEnable(GL_DEPTH_TEST);
    glDepthFunc(GL_LEQUAL);
    glDisable(GL_CULL_FACE);
    glEnable(GL_BLEND);
    glBlendFunc(GL_SRC_ALPHA, GL_ONE_MINUS_SRC_ALPHA);

    auto drawMesh = [&](GLuint vao, GLuint vbo, size_t count, float emissive,
                        bool useShadow) {
        if (count == 0) return;
        glUseProgram(mainProg_.id);
        if (mainProg_.uVP >= 0)
            glUniformMatrix4fv(mainProg_.uVP, 1, GL_FALSE, vp);
        if (mainProg_.uLightVP >= 0)
            glUniformMatrix4fv(mainProg_.uLightVP, 1, GL_FALSE, lightVp);
        if (mainProg_.uSunDir >= 0)
            glUniform3fv(mainProg_.uSunDir, 1, sun.dir);
        if (mainProg_.uSunColor >= 0)
            glUniform3fv(mainProg_.uSunColor, 1, sun.color);
        if (mainProg_.uAmbient >= 0)
            glUniform3fv(mainProg_.uAmbient, 1, sun.ambient);
        if (mainProg_.uFogColor >= 0)
            glUniform3fv(mainProg_.uFogColor, 1, sun.horizon);
        if (mainProg_.uCamPos >= 0)
            glUniform3f(mainProg_.uCamPos, cam[0], cam[1], cam[2]);
        if (mainProg_.uEmissive >= 0)
            glUniform1f(mainProg_.uEmissive, emissive);
        if (mainProg_.uShadowOn >= 0)
            glUniform1f(mainProg_.uShadowOn, useShadow ? 1.0f : 0.0f);
        glActiveTexture(GL_TEXTURE0);
        glBindTexture(GL_TEXTURE_2D,
                      useShadow && shadowTex_ ? shadowTex_ : dummyTex_);
        if (mainProg_.uShadow >= 0) glUniform1i(mainProg_.uShadow, 0);
        bindMesh(vao, vbo);
        glDrawArrays(GL_TRIANGLES, 0, static_cast<GLsizei>(count));
        unbindMesh();
    };
    drawMesh(staticVao_, staticVbo_, staticCount_, 0.0f, shadowOn);
    drawMesh(dynamicVao_, dynamicVbo_, dynamicBuilder_.vertexCount(), 0.0f,
             shadowOn);
    drawMesh(emissiveVao_, emissiveVbo_, emissiveBuilder_.vertexCount(), 1.0f,
             false);
    glUseProgram(0);

    // 渲染自检：前几帧查 GL 错误并报顶点量，之后低频抽查。
    if (frameCount_ <= 3 || frameCount_ % 600 == 0) {
        checkGlError("drawFrame");
        pfLog("frame=%u size=%dx%d static=%zu dynamic=%zu emissive=%zu "
              "shadow=%d fallback=%d",
              frameCount_, width_, height_, staticCount_,
              dynamicBuilder_.vertexCount(),
              emissiveBuilder_.vertexCount(), shadowOn ? 1 : 0,
              mainFallback_ ? 1 : 0);
    }
    return enteredNear;
}

}  // namespace peachfarm

extern "C" {

void pf_gl_surface_created(PfGame* game, uint32_t taColorArgb) {
    if (game) game->renderer.surfaceCreated(taColorArgb);
}
void pf_gl_surface_changed(PfGame* game, int width, int height) {
    if (game) game->renderer.surfaceChanged(width, height);
}
int pf_gl_draw_frame(PfGame* game, float dt, float joyX, float joyY,
                     float camYaw, float camPitch, int firstPerson) {
    if (!game) return 0;
    return game->renderer.drawFrame(game->game, dt, joyX, joyY, camYaw,
                                    camPitch, firstPerson != 0, game->hud)
               ? 1
               : 0;
}

}  // extern "C"
