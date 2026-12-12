#include "photo_decoder.h"
#include "scanlines.h"
#include <jni.h>
#include <libheif/heif.h>

namespace {
// 只在同步 JNI 调用期间借用可写像素，失败和异常路径也要归还给 Android。
class LockedBitmap {
    JNIEnv* const env;
    const jobject bitmap;

public:
    Target view;

    LockedBitmap(JNIEnv* env, jobject bitmap) : env(env), bitmap(bitmap) {}
    LockedBitmap(const LockedBitmap&) = delete;
    LockedBitmap& operator=(const LockedBitmap&) = delete;

    bool lock() {
        auto& info = view.info;
        return bitmap && AndroidBitmap_getInfo(env, bitmap, &info) == ANDROID_BITMAP_RESULT_SUCCESS &&
            info.format == ANDROID_BITMAP_FORMAT_RGBA_8888 && dimensions(info.width, info.height) &&
            info.stride >= info.width * 4 &&
            AndroidBitmap_lockPixels(env, bitmap, &view.pixels) == ANDROID_BITMAP_RESULT_SUCCESS;
    }

    ~LockedBitmap() {
        if (view.pixels) AndroidBitmap_unlockPixels(env, bitmap);
    }
};
}  // namespace

extern "C" JNIEXPORT jint JNICALL JNI_OnLoad(JavaVM*, void*) {
    return heif_init(nullptr).code == heif_error_Ok ? JNI_VERSION_1_6 : JNI_ERR;
}

extern "C" JNIEXPORT void JNICALL JNI_OnUnload(JavaVM*, void*) {
    heif_deinit();
}

extern "C" JNIEXPORT jlong JNICALL
Java_com_github_gbandszxc_lunariafiles_domain_NativePhotoDecoder_process(
    JNIEnv* env, jobject, jobject buffer, jboolean jxl, jobject bitmap) {
    const jlong length = env->GetDirectBufferCapacity(buffer);
    auto* bytes = static_cast<const uint8_t*>(env->GetDirectBufferAddress(buffer));
    if (!bytes || length <= 0 || length > (64L << 20)) return 0;

    LockedBitmap output(env, bitmap);
    if (bitmap && !output.lock()) return 0;
    try {
        const Input input{bytes, static_cast<size_t>(length)};
        return (jxl ? jpegXl : heic)(input, bitmap ? &output.view : nullptr);
    } catch (...) {
        // 不能让原生异常跨越 JNI。Kotlin 层可尝试其他解码器或显示单页失败。
        return 0;
    }
}

extern "C" JNIEXPORT jboolean JNICALL
Java_com_github_gbandszxc_lunariafiles_domain_NativePhotoDecoder_reduce(
    JNIEnv* env, jobject, jobject source, jobject bitmap, jboolean opaque) {
    LockedBitmap input(env, source);
    LockedBitmap output(env, bitmap);
    if (!input.lock() || !output.lock()) return JNI_FALSE;
    const auto& info = input.view.info;
    if (!output.view.fits(info.width, info.height)) return JNI_FALSE;
    try {
        const auto& dest = output.view.info;
        if (opaque && info.width <= 2 * dest.width && info.height <= 2 * dest.height) {
            reduceOpaque(input.view, output.view);
            return JNI_TRUE;
        }
        // libavif 已按 Android 要求预乘，避免缩放时再次乘以透明度。
        Scanlines rows(info.width, info.height, output.view.info, output.view.pixels, false);
        const auto* data = static_cast<const uint8_t*>(input.view.pixels);
        for (uint32_t y = 0; y < info.height; ++y) {
            rows.write(0, y, info.width, data + size_t(y) * info.stride);
        }
        return rows.complete();
    } catch (...) {
        return JNI_FALSE;
    }
}
