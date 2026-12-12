#pragma once

#include <android/bitmap.h>
#include <algorithm>
#include <atomic>
#include <cstdint>
#include <cstring>
#include <memory>
#include <mutex>
#include <new>

// libjxl 会由不同线程乱序交付一行的片段。按源像素覆盖面积缩小，
// 凑齐一行就写回 Bitmap，不分配完整的原尺寸 RGBA 画布。
class Scanlines {
    struct Color {
        float rgba[4]{};

        template<int Channels>
        void add(const uint8_t* pixel, float weight, bool premultiply) {
            const float alpha = Channels == 4 ? pixel[3] : 255;
            rgba[3] += weight * alpha;
            if (premultiply) weight *= alpha / 255.f;
            for (int c = 0; c < 3; ++c) rgba[c] += weight * pixel[c];
        }
    };

    struct Row {
        std::mutex lock;
        std::unique_ptr<Color[]> sums;
        uint64_t covered = 0;
    };

    const uint32_t width, height;
    const AndroidBitmapInfo dest;
    uint8_t* const pixels;
    const bool premultiply;
    std::unique_ptr<Row[]> rows;
    std::atomic<uint32_t> completed{0};
    std::atomic<bool> failed{false};

    template<int Channels>
    void accumulate(uint32_t y, uint32_t dy, uint32_t x, uint32_t count, const uint8_t* input) {
        Row& row = rows[y];
        const std::lock_guard<std::mutex> guard(row.lock);
        if (!row.sums) row.sums.reset(new (std::nothrow) Color[dest.width]());
        if (!row.sums) {
            failed = true;
            return;
        }

        // 横纵坐标各放大到整数网格。一枚源像素至多跨越两列、两行。
        const uint64_t start = uint64_t(x) * dest.width;
        uint32_t col = start / width;
        uint32_t remaining = width - start % width;
        for (uint32_t i = 0; i < count; ++i, input += Channels) {
            const uint32_t dx = std::min(remaining, dest.width);
            row.sums[col].add<Channels>(input, float(dx) * dy, premultiply);
            remaining -= dx;
            if (remaining == 0) {
                ++col;
                const uint32_t extra = dest.width - dx;
                if (extra != 0) row.sums[col].add<Channels>(input, float(extra) * dy, premultiply);
                remaining = width - extra;
            }
        }
        row.covered += uint64_t(count) * dy;
        if (row.covered != uint64_t(width) * height) return;

        uint8_t* out = pixels + size_t(y) * dest.stride;
        const float divisor = 1.f / (float(width) * height);
        for (uint32_t i = 0; i < dest.width; ++i) {
            for (float value : row.sums[i].rgba) {
                *out++ = static_cast<uint8_t>(std::min(255.f, value * divisor + 0.5f));
            }
        }
        row.sums.reset();
        ++completed;
    }

public:
    Scanlines(uint32_t width, uint32_t height, const AndroidBitmapInfo& target, void* output, bool premultiply)
        : width(width), height(height), dest(target), pixels(static_cast<uint8_t*>(output)),
          premultiply(premultiply), rows(new Row[target.height]) {}

    template<int Channels = 4>
    void write(uint32_t x, uint32_t y, uint32_t count, const uint8_t* input) {
        if (failed || x >= width || y >= height || count > width - x) {
            failed = true;
            return;
        }
        if (width == dest.width && height == dest.height) {
            uint8_t* out = pixels + size_t(y) * dest.stride + x * 4;
            if constexpr (Channels == 3) {
                for (uint32_t i = 0; i < count; ++i, input += 3, out += 4) {
                    std::memcpy(out, input, 3);
                    out[3] = 255;
                }
            } else if (!premultiply) {
                std::memcpy(out, input, count * 4);
            } else {
                for (uint32_t i = 0; i < count; ++i, input += Channels, out += 4) {
                    for (int c = 0; c < 3; ++c) out[c] = (input[c] * input[3] + 127) / 255;
                    out[3] = input[3];
                }
            }
            completed += count;
            return;
        }

        const uint64_t start = uint64_t(y) * dest.height;
        const uint32_t line = start / height;
        const uint32_t dy = std::min<uint32_t>(height - start % height, dest.height);
        accumulate<Channels>(line, dy, x, count, input);
        if (dy < dest.height) accumulate<Channels>(line + 1, dest.height - dy, x, count, input);
    }

    bool complete() const {
        return !failed && completed == (width == dest.width && height == dest.height
            ? width * height : dest.height);
    }
};
