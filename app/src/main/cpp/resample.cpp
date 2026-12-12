#include "photo_decoder.h"
#include <algorithm>
#include <array>
#include <cmath>
#include <vector>

namespace {
// libavif 已用整数倍采样到不超过目标两倍的中间图。Lanczos3 的半径最多为 6，
// 逐行复用 12 行横向计算结果，不需要第二张中间图。
constexpr int kTaps = 12;
using Pixel = std::array<float, 3>;
struct Kernel {
    int begin;
    int end;
    float weights[kTaps];
};

double sinc(double x) {
    if (x == 0) return 1;
    x *= 3.141592653589793;
    return std::sin(x) / x;
}

std::vector<Kernel> filters(int source, int target) {
    const double scale = double(source) / target;
    std::vector<Kernel> result(target);
    for (int i = 0; i < target; ++i) {
        auto& kernel = result[i];
        const double center = (i + 0.5) * scale - 0.5;
        kernel.begin = std::max(0, int(std::ceil(center - 3 * scale)));
        kernel.end = std::min({source, kernel.begin + kTaps, int(std::ceil(center + 3 * scale))});
        double sum = 0;
        for (int j = kernel.begin; j < kernel.end; ++j) {
            const double x = (j - center) / scale;
            const double weight = sinc(x) * sinc(x / 3);
            kernel.weights[j - kernel.begin] = static_cast<float>(weight);
            sum += weight;
        }
        for (int j = 0; j < kernel.end - kernel.begin; ++j) kernel.weights[j] /= sum;
    }
    return result;
}
}  // namespace

void reduceOpaque(const Target& input, const Target& output) {
    const int width = output.info.width;
    const auto horizontal = filters(input.info.width, width);
    const auto vertical = filters(input.info.height, output.info.height);
    std::vector<Pixel> cache(width * kTaps);
    std::vector<Pixel> line(width);
    int next = 0;
    for (int y = 0; y < int(output.info.height); ++y) {
        const auto& v = vertical[y];
        for (; next < v.end; ++next) {
            const auto* src = static_cast<const uint8_t*>(input.pixels) + next * input.info.stride;
            auto* row = cache.data() + (next % kTaps) * width;
            for (int x = 0; x < width; ++x) {
                const auto& h = horizontal[x];
                Pixel sum{};
                for (int i = h.begin; i < h.end; ++i) {
                    const float weight = h.weights[i - h.begin];
                    for (int c = 0; c < 3; ++c) sum[c] += src[i * 4 + c] * weight;
                }
                row[x] = sum;
            }
        }

        std::fill(line.begin(), line.end(), Pixel{});
        for (int i = v.begin; i < v.end; ++i) {
            const auto* row = cache.data() + (i % kTaps) * width;
            const float weight = v.weights[i - v.begin];
            for (int x = 0; x < width; ++x) {
                for (int c = 0; c < 3; ++c) line[x][c] += row[x][c] * weight;
            }
        }
        auto* out = static_cast<uint8_t*>(output.pixels) + y * output.info.stride;
        for (const auto& pixel : line) {
            for (float value : pixel) *out++ = static_cast<uint8_t>(std::clamp(value + 0.5f, 0.f, 255.f));
            *out++ = 255;
        }
    }
}
