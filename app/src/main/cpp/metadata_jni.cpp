#include <jni.h>
#include <vector>
#include "metadata_core.h"

namespace {
TagLib::String fromJava(JNIEnv *env, jstring value) {
    const auto *chars = env->GetStringChars(value, nullptr);
    if(!chars) throw std::runtime_error("Could not read string");
    // TagLib's UTF16 constructor requires a BOM, unlike JNI's UTF-16 code units.
    std::wstring wide(1, 0xfeff);
    for(jsize i = 0; i < env->GetStringLength(value); ++i) wide.push_back(chars[i]);
    env->ReleaseStringChars(value, chars);
    return TagLib::String(wide, TagLib::String::UTF16);
}
jstring toJava(JNIEnv *env, const TagLib::String &value) {
    const auto wide = value.toWString();
    std::vector<jchar> chars(wide.begin(), wide.end());
    return env->NewString(chars.data(), static_cast<jsize>(chars.size()));
}
void fail(JNIEnv *env, const char *message) { env->ThrowNew(env->FindClass("java/io/IOException"), message); }
}

extern "C" JNIEXPORT jobjectArray JNICALL
Java_ac_mdiq_podcini_storage_tags_NativeTagCodec_readFields(JNIEnv *env, jobject, jstring path) {
    try {
        const auto fields = PodciniTags::read(fromJava(env, path).to8Bit(true));
        auto result = env->NewObjectArray(fields.size(), env->FindClass("[Ljava/lang/String;"), nullptr);
        for(size_t i = 0; i < fields.size(); ++i) {
            auto values = env->NewObjectArray(fields[i].size(), env->FindClass("java/lang/String"), nullptr);
            int index = 0;
            for(const auto &value : fields[i]) {
                auto text = toJava(env, value);
                env->SetObjectArrayElement(values, index++, text);
                env->DeleteLocalRef(text);
            }
            env->SetObjectArrayElement(result, i, values);
            env->DeleteLocalRef(values);
        }
        return result;
    } catch(const std::exception &e) { fail(env, e.what()); return nullptr; }
}

extern "C" JNIEXPORT void JNICALL
Java_ac_mdiq_podcini_storage_tags_NativeTagCodec_writeFields(JNIEnv *env, jobject, jstring path, jobjectArray input) {
    try {
        if(env->GetArrayLength(input) != 10) throw std::runtime_error("Invalid tag fields");
        PodciniTags::Fields fields;
        for(size_t i = 0; i < fields.size(); ++i) {
            auto values = static_cast<jobjectArray>(env->GetObjectArrayElement(input, i));
            for(jsize j = 0; j < env->GetArrayLength(values); ++j) {
                auto value = static_cast<jstring>(env->GetObjectArrayElement(values, j));
                fields[i].append(fromJava(env, value));
                env->DeleteLocalRef(value);
            }
            env->DeleteLocalRef(values);
        }
        PodciniTags::write(fromJava(env, path).to8Bit(true), fields);
    } catch(const std::exception &e) { fail(env, e.what()); }
}

#include <cstdio>
#include <id3v2tag.h>
#include <synchronizedlyricsframe.h>

extern "C" JNIEXPORT jstring JNICALL
Java_ac_mdiq_podcini_storage_tags_NativeTagCodec_readLyrics(JNIEnv *env, jobject, jstring path) {
    try {
        TagLib::FileRef file(fromJava(env, path).to8Bit(true).c_str(), false);
        if(file.isNull()) return nullptr;
        auto *mp3 = dynamic_cast<TagLib::MPEG::File *>(file.file());
        if(mp3 && mp3->ID3v2Tag()) {
            for(auto *frame : mp3->ID3v2Tag()->frameList("SYLT")) {
                auto *lyrics = dynamic_cast<TagLib::ID3v2::SynchronizedLyricsFrame *>(frame);
                if(!lyrics || lyrics->timestampFormat() != lyrics->AbsoluteMilliseconds) continue;
                TagLib::String lines;
                for(const auto &entry : lyrics->synchedText()) {
                    char stamp[40];
                    std::snprintf(stamp, sizeof(stamp), "[%02u:%02u.%03u]", entry.time/60000, entry.time/1000%60, entry.time%1000);
                    lines += TagLib::String(stamp) + entry.text.stripWhiteSpace() + "\n";
                }
                if(!lines.isEmpty()) return toJava(env, lines);
            }
        }
        auto properties = file.file()->properties();
        for(auto key : {"SYNCEDLYRICS", "LYRICS", "UNSYNCEDLYRICS"}) {
            auto values = properties.value(key);
            if(!values.isEmpty()) return toJava(env, values.toString("\n"));
        }
        return nullptr;
    } catch(const std::exception &e) { fail(env, e.what()); return nullptr; }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_ac_mdiq_podcini_storage_tags_NativeTagCodec_addCover(JNIEnv *env, jobject, jstring path, jbyteArray jpeg) {
    try {
        const auto filename = fromJava(env, path).to8Bit(true);
        TagLib::FileRef file(filename.c_str(), true, TagLib::AudioProperties::Fast);
        PodciniTags::validate(file);
        if(!file.complexProperties("PICTURE").isEmpty()) return false;
        const auto size = env->GetArrayLength(jpeg);
        TagLib::ByteVector data(size, 0);
        env->GetByteArrayRegion(jpeg, 0, size, reinterpret_cast<jbyte *>(data.data()));
        if(!file.setComplexProperties("PICTURE", {{{"data", data}, {"mimeType", "image/jpeg"},
             {"pictureType", "Front Cover"}}}) || !file.save()) return false;
        TagLib::FileRef check(filename.c_str(), false);
        const auto pictures = check.complexProperties("PICTURE");
        return !pictures.isEmpty() && pictures.front().value("data").toByteVector() == data;
    } catch(const std::exception &e) { fail(env, e.what()); return false; }
}
