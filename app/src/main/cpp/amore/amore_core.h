// AmoreChat 共享 C++17 核心（amore_core，fix38/fix51 新增）：
// 与农场核心（peachfarm-cpp-core）并列的第二共享核心，双端工程内
// 同步副本逐文件一致（安卓 app/src/main/cpp/amore/、
// iOS AmoreChat/AmoreCpp/）。只下沉纯文本/字节函数，宿主失败回退
// 原 Kotlin/Swift 实现（原实现保留不删）。
//
// 语义定版（读双端原实现后写死，mode 区分已漂移处）：
//  mode 0 = 安卓语义，mode 1 = iOS 语义。
// A. Token 估算：双端公式等价 (6*CJK + other)/4，计数单位 UTF-16
//    code unit（CJK=U+4E00..U+9FFF 计 1.5，代理对计 2 个 other）。
//    estimate 的附加开销双端不同（安卓 +16/条、附件非 localOnly
//    +2048；iOS 无附加），留在宿主求和，核心只批量估文本。
//    fitToCapacity 只有安卓有（iOS 无此函数），核心按安卓实现。
// B. 标记剥离：安卓 [[锁手机:分钟]]/[[解锁手机]]（容忍全角冒号/
//    空格/分钟后缀、独占一行才算决定、剥标记保留段落）；
//    iOS 只有独立行 [[锁手机]]（代码围栏内不算决定、固定 10 分钟）。
//    摘要 clean：安卓 <think|thinking> 大小写不敏感成对剥离，
//    iOS 只有小写 <think>；未闭合不剥（与原正则一致）。
// C. ZIP JSON 转义双端线格式不同：安卓 \b\f 写 \u0008/\u000c，
//    iOS 写 \b/\f 短形式——mode 区分，逐字节与原实现不变。
//    CRC32 为标准 IEEE（poly 0xEDB88320）slicing-by-8，状态为
//    未取反的 running 值（初值 0xFFFFFFFF，结果 ~state）。
// 记忆网：双端语义已漂移（安卓 bigrams 重叠打分 vs iOS topics
//    二元组+英文词），本轮只下沉共用原语（topics/bigrams 重叠/
//    子串命中），宿主主路径暂不切换，待用户定版。
//
// 所有文本接口入参为 UTF-8 字节+长度；非法 UTF-8 返回 -1，
// 宿主据此回退原实现。批量接口一次传打包缓冲+长度数组，
// 避免逐条跨桥。线程：纯函数无状态（CRC 表只读），可并发调用。
#pragma once

#include <cstddef>
#include <cstdint>

#ifdef __cplusplus
extern "C" {
#endif

enum {
    AC_MODE_ANDROID = 0,
    AC_MODE_IOS = 1,
};

// ---- A. Token 估算 + 容量截断 ----
// 单文本估算；非法 UTF-8 返回 -1。
int64_t ac_tokens_utf8(const uint8_t* data, size_t len);
// 批量：packed 为各文本首尾相接，lens[i] 为第 i 段字节数。
// 成功返回 0 并填 out[i]；任一段非法 UTF-8 返回 -1（out 未定义）。
int ac_tokens_batch(const uint8_t* packed, const int32_t* lens,
                    int32_t count, int64_t* out);
// 安卓 ContextCompactor.fitToCapacity 的保留掩码版：costs[i] 为
// 第 i 条 estimate 成本，isAssistant[i]!=0 表示 role==assistant，
// hasHead!=0 表示首条是摘要头。keepOut[i] 填 0/1。恒返回 0。
int ac_fit_capacity(const int64_t* costs, const uint8_t* isAssistant,
                    int32_t count, int32_t hasHead, int64_t capacity,
                    int64_t reserveTokens, uint8_t* keepOut);

// ---- B. 标记剥离 / 摘要 clean ----
// transform 操作码：
enum {
    AC_OP_LOCK_STRIP = 0,       // 锁标记剥离（mode 区分）
    AC_OP_LOCK_VISIBLE = 1,     // 流式可见文本（mode 区分）
    AC_OP_SUMMARY_CLEAN = 2,    // 摘要 think 剥离+trim（mode 区分）
    AC_OP_STRIP_MEMORY = 3,     // <memory>...</memory> 剥离（安卓）
    AC_OP_STRIP_MEMORY_MEDIA = 4, // memory + 历史媒体链接省略（安卓 data 清洗）
    AC_OP_TOPICS_IOS = 5,       // iOS topics，'\n' 连接（记忆原语，未接主路径）
    AC_OP_BIGRAMS_ANDROID = 6,  // 安卓 bigrams 集合，'\n' 连接（同上）
};
// out 为 nullptr 时只算长度。成功返回 0 并填 *outLen；
// outCap 不足返回 1 并填所需长度；非法 UTF-8 返回 -1。
int ac_transform(int32_t op, int32_t mode, const uint8_t* in, size_t inLen,
                 uint8_t* out, size_t outCap, size_t* outLen);
// 锁决定解析：kind 0=无 1=锁 2=解锁；minutes 安卓夹 5..60 缺省 10，
// iOS 固定 10。成功 0，非法 UTF-8 -1。
int ac_lock_parse(int32_t mode, const uint8_t* in, size_t inLen,
                  int32_t* kind, int32_t* minutes);
// 安卓 OperitSummaryPrompt.finish 全量：clean+截 REVIEW_MARKER+
// 可选对话回顾（roles/contents 为打包缓冲，lens 各段字节数，
// isUser[i]!=0 时 head/tail=240/96 否则 280/120，按 UTF-16 长度，
// 切断代理对处以 U+FFFD 代替孤代理）。返回约定同 ac_transform。
int ac_summary_finish_android(
    const uint8_t* text, size_t textLen, int32_t reviewEnabled,
    const uint8_t* title, size_t titleLen,
    const uint8_t* rolesPacked, const int32_t* roleLens,
    const uint8_t* contentsPacked, const int32_t* contentLens,
    const uint8_t* isUser, int32_t count,
    uint8_t* out, size_t outCap, size_t* outLen);

// ---- C. ZIP JSON 转义 + CRC32 + UTF-8 校验 ----
// JSON 字符串内容转义（不含外层引号）。out 为 nullptr 只算长度，
// 返回转义后字节数。mode 区分 \b\f 写法（见头注释）。
size_t ac_json_escape(int32_t mode, const uint8_t* in, size_t inLen,
                      uint8_t* out);
// CRC32 slicing-by-8：state 初值 0xFFFFFFFF，最终值 ~state。
uint32_t ac_crc32(const uint8_t* data, size_t len, uint32_t state);
// 跨块 UTF-8 校验（iOS ZIPWireBody.UTF8State 语义）：
// remaining/lo/hi 为状态进出（初值 0/0x80/0xBF），合法返回 1。
int ac_utf8_validate(const uint8_t* in, size_t inLen,
                     int32_t* remaining, int32_t* lo, int32_t* hi);

// ---- 记忆网原语（未接主路径，待语义定版） ----
// 安卓 bigrams 重叠：query 与每段文本的 distinct bigram 交集大小。
int ac_bigram_overlap_batch(const uint8_t* query, size_t queryLen,
                            const uint8_t* packed, const int32_t* lens,
                            int32_t count, int32_t* out);
// 子串命中打分核：每段 haystack 包含多少个 needle（字节子串，
// 合法 UTF-8 下等价于字符串 contains）。
int ac_substring_hits_batch(const uint8_t* hayPacked, const int32_t* hayLens,
                            int32_t hayCount,
                            const uint8_t* needlePacked,
                            const int32_t* needleLens, int32_t needleCount,
                            int32_t* out);

#ifdef __cplusplus
}  // extern "C"
#endif

#ifdef __cplusplus
extern "C" {
#endif
// ---- fix39 新增：JSON 字符串进出（iOS 按同协议接） ----
// 统一约定：入参为 UTF-8 JSON 对象字节+长度，出参为 UTF-8 JSON
// 对象；out 为 nullptr 只算长度，成功 0 并填 *outLen，outCap
// 不足返回 1 并填所需长度，非法 UTF-8/JSON/字段类型返回 -1，
// 宿主据此回退原实现。字符串长度/截断按 UTF-16 code unit
// （与 Kotlin String / Swift 桥接后的 NSString 语义对齐），
// 切断代理对的孤代理在 JSON 里写 \uXXXX 转义原样保留。
// 字段协议全文见 README「fix39 JSON 协议」。
int amore_markdown_split(const uint8_t* json, size_t jsonLen,
                         uint8_t* out, size_t outCap, size_t* outLen);
int amore_markdown_latex_prepare(const uint8_t* json, size_t jsonLen,
                                 uint8_t* out, size_t outCap, size_t* outLen);
int amore_markdown_import_split(const uint8_t* json, size_t jsonLen,
                                uint8_t* out, size_t outCap, size_t* outLen);
int amore_history_search(const uint8_t* json, size_t jsonLen,
                         uint8_t* out, size_t outCap, size_t* outLen);
int amore_history_recall(const uint8_t* json, size_t jsonLen,
                         uint8_t* out, size_t outCap, size_t* outLen);
int amore_memory_extract(const uint8_t* json, size_t jsonLen,
                         uint8_t* out, size_t outCap, size_t* outLen);
int amore_memory_recall(const uint8_t* json, size_t jsonLen,
                        uint8_t* out, size_t outCap, size_t* outLen);
int amore_memory_build(const uint8_t* json, size_t jsonLen,
                       uint8_t* out, size_t outCap, size_t* outLen);
int amore_memory_worldbook(const uint8_t* json, size_t jsonLen,
                           uint8_t* out, size_t outCap, size_t* outLen);
#ifdef __cplusplus
}  // extern "C"
#endif
