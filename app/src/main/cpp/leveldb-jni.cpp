/**
 * LevelDB JNI 胶水层。
 *
 * 与原版 android-leveldb 的区别：
 * - 接口面向「句柄常驻」设计：open 一次，get/put/delete 直接走全局 DB*，
 *   不再每次调用都构造/析构（原版每次编辑都重新 open，是卡顿来源之一）。
 * - keysWithPrefix 用 leveldb 原生迭代器一次遍历，O(数据量)。
 */
#include <jni.h>
#include <string>
#include <vector>
#include <android/log.h>

#include "leveldb/db.h"
#include "leveldb/cache.h"
#include "leveldb/comparator.h"

static leveldb::DB* g_db = nullptr;
static leveldb::ReadOptions g_ro;
static leveldb::WriteOptions g_wo;

#define LOG_TAG "BTR-Native"
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO, LOG_TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, LOG_TAG, __VA_ARGS__)

extern "C" {

JNIEXPORT void JNICALL
Java_com_btr_next_core_NativeLevelDb_nativeOpen(JNIEnv* env, jobject, jstring path) {
    if (g_db) return; // 句柄常驻：已打开则直接复用
    const char* p = env->GetStringUTFChars(path, nullptr);
    leveldb::Options opts;
    opts.create_if_missing = false;
    // MCPE 存档使用自定义压缩；leveldb-mcpe 内部已处理，这里保持默认
    leveldb::Status s = leveldb::DB::Open(opts, p, &g_db);
    env->ReleaseStringUTFChars(path, p);
    if (!s.ok()) LOGE("open failed: %s", s.ToString().c_str());
    else LOGI("leveldb opened");
}

JNIEXPORT jbyteArray JNICALL
Java_com_btr_next_core_NativeLevelDb_nativeGet(JNIEnv* env, jobject, jbyteArray key) {
    if (!g_db) return nullptr;
    jsize len = env->GetArrayLength(key);
    jbyte* kb = env->GetByteArrayElements(key, nullptr);
    std::string value;
    leveldb::Slice ks(reinterpret_cast<char*>(kb), len);
    leveldb::Status s = g_db->Get(g_ro, ks, &value);
    env->ReleaseByteArrayElements(key, kb, JNI_ABORT);
    if (!s.ok()) return nullptr;
    jbyteArray out = env->NewByteArray(static_cast<jsize>(value.size()));
    env->SetByteArrayRegion(out, 0, static_cast<jsize>(value.size()),
                            reinterpret_cast<const jbyte*>(value.data()));
    return out;
}

JNIEXPORT void JNICALL
Java_com_btr_next_core_NativeLevelDb_nativePut(JNIEnv* env, jobject,
                                               jbyteArray key, jbyteArray value) {
    if (!g_db) return;
    jbyte* kb = env->GetByteArrayElements(key, nullptr);
    jsize kl = env->GetArrayLength(key);
    jbyte* vb = env->GetByteArrayElements(value, nullptr);
    jsize vl = env->GetArrayLength(value);
    g_db->Put(g_wo, leveldb::Slice(reinterpret_cast<char*>(kb), kl),
              leveldb::Slice(reinterpret_cast<char*>(vb), vl));
    env->ReleaseByteArrayElements(key, kb, JNI_ABORT);
    env->ReleaseByteArrayElements(value, vb, JNI_ABORT);
}

JNIEXPORT void JNICALL
Java_com_btr_next_core_NativeLevelDb_nativeDelete(JNIEnv* env, jobject, jbyteArray key) {
    if (!g_db) return;
    jbyte* kb = env->GetByteArrayElements(key, nullptr);
    jsize kl = env->GetArrayLength(key);
    g_db->Delete(g_wo, leveldb::Slice(reinterpret_cast<char*>(kb), kl));
    env->ReleaseByteArrayElements(key, kb, JNI_ABORT);
}

JNIEXPORT jobjectArray JNICALL
Java_com_btr_next_core_NativeLevelDb_nativeKeysWithPrefix(JNIEnv* env, jobject,
                                                          jbyteArray prefix) {
    if (!g_db) return env->NewObjectArray(0, env->FindClass("[B"), nullptr);
    jbyte* pb = env->GetByteArrayElements(prefix, nullptr);
    jsize pl = env->GetArrayLength(prefix);
    leveldb::Slice ps(reinterpret_cast<char*>(pb), pl);

    std::vector<std::string> keys;
    leveldb::Iterator* it = g_db->NewIterator(g_ro);
    for (it->Seek(ps); it->Valid() && it->key().starts_with(ps); it->Next()) {
        keys.emplace_back(it->key().data(), it->key().size());
    }
    delete it;
    env->ReleaseByteArrayElements(prefix, pb, JNI_ABORT);

    jclass byteArrayClass = env->FindClass("[B");
    jobjectArray out = env->NewObjectArray(static_cast<jsize>(keys.size()), byteArrayClass, nullptr);
    for (size_t i = 0; i < keys.size(); i++) {
        jbyteArray arr = env->NewByteArray(static_cast<jsize>(keys[i].size()));
        env->SetByteArrayRegion(arr, 0, static_cast<jsize>(keys[i].size()),
                                reinterpret_cast<const jbyte*>(keys[i].data()));
        env->SetObjectArrayElement(out, static_cast<jsize>(i), arr);
    }
    return out;
}

JNIEXPORT void JNICALL
Java_com_btr_next_core_NativeLevelDb_nativeClose(JNIEnv*, jobject) {
    delete g_db;
    g_db = nullptr;
    LOGI("leveldb closed");
}

} // extern "C"
