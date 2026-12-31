# 蜜桃农场 native 库：共享 C++17 核心（peachfarm/ 为
# ~/workspace/peachfarm-cpp-core 的同步副本）+ JNI 桥。
# NDK 版本在 app/build.gradle.kts 的 ndkVersion 写明（27.2.12479018 / r27c），
# CMake 版本由 Gradle externalNativeBuild 指定（3.22.1）。
cmake_minimum_required(VERSION 3.22.1)
project(peachfarm CXX)

add_library(peachfarm SHARED
    peachfarm/farm_core.cpp
    peachfarm/farm_geometry.cpp
    peachfarm/farm_render_gl.cpp
    peachfarm_jni.cpp
    # fix38 amore_core 共享核心（amore/ 为 ~/workspace/amore-cpp-core
    # 同步副本，与 iOS 同一份）：token/标记/摘要/ZIP 转义+CRC32，
    # fix39 追加 Markdown/历史/记忆网 JSON 进出 API。
    amore/amore_core.cpp
    amore_jni.cpp)

target_compile_features(peachfarm PRIVATE cxx_std_17)
target_compile_options(peachfarm PRIVATE
    -O2 -fvisibility=hidden -ffunction-sections -fdata-sections
    -Wall -Wextra -Wno-unused-parameter)
target_link_options(peachfarm PRIVATE -Wl,--gc-sections)
# STL 选 c++_static（Gradle arguments 传 -DANDROID_STL=c++_static）：
# 单 .so 自包含，不用打包 libc++_shared.so，也避开与 App 内其他
# native 库的 STL 版本不一致；代价是每个 ABI 的 .so 略大（估计 +0.3~0.6MB）。
# fix40：链 GLESv2+EGL 而非 GLESv3——ES2-only 设备没有 libGLESv3.so，
# 直接链接会在 loadLibrary 阶段失败；ES3 入口（VAO/glDrawBuffers 等）
# 运行时 eglGetProcAddress 解析，上下文版本探测后走 ES3/ES2 双路径。
target_link_libraries(peachfarm PRIVATE GLESv2 EGL log)
