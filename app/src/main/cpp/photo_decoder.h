#pragma once

#include <android/bitmap.h>
#include <cstddef>
#include <cstdint>

constexpr uint64_t kMaxPixels = 64000000;
constexpr size_t kWorkLimit = 384U << 20;

struct Input {
    const uint8_t* data;
    size_t size;
};

struct Target {
    AndroidBitmapInfo info{};
    void* pixels = nullptr;

    bool fits(uint32_t width, uint32_t height) const {
        return info.width <= width && info.height <= height;
    }
};

inline int64_t dimensions(uint32_t w, uint32_t h) {
    if (!w || !h || w > 65536 || h > 65536 || uint64_t(w) * h > kMaxPixels) return 0;
    return (int64_t(w) << 32) | h;
}

int64_t jpegXl(Input input, const Target* target);
int64_t heic(Input input, const Target* target);
void reduceOpaque(const Target& input, const Target& output);
