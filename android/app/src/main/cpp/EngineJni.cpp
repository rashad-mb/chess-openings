#include <jni.h>

#include <string>
#include <vector>

#include "EngineBridge.h"

extern "C" JNIEXPORT void JNICALL
Java_com_rashadmb_chess_Engine_setStop(JNIEnv *, jclass, jboolean isStopped) { engine_set_stop(isStopped); }

/// Returns one string per move found: its score, then the expected line, such as "34 e2e4 e7e5".
extern "C" JNIEXPORT jobjectArray JNICALL
Java_com_rashadmb_chess_Engine_analyse(JNIEnv *env, jclass, jstring fen, jstring onlyMove, jint depth, jint count) {
    const char *fenText = env->GetStringUTFChars(fen, nullptr);
    const char *moveText = onlyMove ? env->GetStringUTFChars(onlyMove, nullptr) : nullptr;
    std::vector<EngineLine> lines(count);
    int found = engine_analyse(fenText, moveText, depth, count, lines.data());
    env->ReleaseStringUTFChars(fen, fenText);
    if (moveText) env->ReleaseStringUTFChars(onlyMove, moveText);

    jobjectArray result = env->NewObjectArray(found, env->FindClass("java/lang/String"), nullptr);
    for (int i = 0; i < found; i++) {
        std::string text = std::to_string(lines[i].centipawns) + " " + lines[i].line;
        jstring item = env->NewStringUTF(text.c_str());
        env->SetObjectArrayElement(result, i, item);
        env->DeleteLocalRef(item);
    }
    return result;
}
