#include "photo_decoder.h"
#include "scanlines.h"
#include <jxl/cms.h>
#include <jxl/decode.h>
#include <jxl/thread_parallel_runner.h>
#include <algorithm>
#include <atomic>
#include <cstdlib>
#include <memory>

namespace {
// 同样的长宽，渐进帧、额外通道与无损编码可能需要完全不同的工作集。
// 限制一次解码中所有线程仍在使用的 libjxl 分配，保留 malloc 的对齐。
struct Budget {
    struct alignas(std::max_align_t) Block {
        size_t bytes;
    };
    std::atomic<size_t> used{0};
    std::atomic<size_t> limit{kWorkLimit};

    void allowModularPlanes(const JxlBasicInfo& info) {
        // Modular 无损流会先预留整幅 int32 通道，读完全局变换后才能释放并按块处理。
        // 只为已通过尺寸检查的颜色和透明通道放宽总量，额外通道不会无限放大预算。
        if (!info.uses_original_profile) return;
        const size_t channels = std::min(3U, info.num_color_channels) + (info.alpha_bits != 0);
        const size_t planes = size_t(info.xsize) * info.ysize * channels * sizeof(int32_t);
        limit = std::max(kWorkLimit, planes + (32U << 20));
    }

    static void* allocate(void* opaque, size_t size) {
        if (size > kWorkLimit - sizeof(Block)) return nullptr;
        auto& budget = *static_cast<Budget*>(opaque);
        const size_t bytes = size + sizeof(Block);
        size_t current = budget.used.load();
        do {
            if (current > budget.limit.load() - bytes) return nullptr;
        } while (!budget.used.compare_exchange_weak(current, current + bytes));
        if (auto* memory = std::malloc(bytes)) {
            auto* block = new (memory) Block{bytes};
            return block + 1;
        }
        budget.used -= bytes;
        return nullptr;
    }

    static void release(void* opaque, void* address) {
        if (!address) return;
        auto* block = static_cast<Block*>(address) - 1;
        static_cast<Budget*>(opaque)->used -= block->bytes;
        std::free(block);
    }
};
}  // namespace

int64_t jpegXl(Input input, const Target* target) {
    Budget budget;
    const JxlMemoryManager manager{&budget, Budget::allocate, Budget::release};
    const auto runner = std::unique_ptr<void, decltype(&JxlThreadParallelRunnerDestroy)>(
        target ? JxlThreadParallelRunnerCreate(&manager, 3) : nullptr, JxlThreadParallelRunnerDestroy);
    const auto decoder = std::unique_ptr<JxlDecoder, decltype(&JxlDecoderDestroy)>(
        JxlDecoderCreate(&manager), JxlDecoderDestroy);
    auto* d = decoder.get();
    if (!d) return 0;
    int events = JXL_DEC_BASIC_INFO;
    if (target) {
        events |= JXL_DEC_COLOR_ENCODING | JXL_DEC_FULL_IMAGE;
        if (!runner ||
            JxlDecoderSetParallelRunner(d, JxlThreadParallelRunner, runner.get()) != JXL_DEC_SUCCESS ||
            JxlDecoderSetCms(d, *JxlGetDefaultCms()) != JXL_DEC_SUCCESS ||
            JxlDecoderSetUnpremultiplyAlpha(d, JXL_TRUE) != JXL_DEC_SUCCESS) return 0;
    }
    if (JxlDecoderSubscribeEvents(d, events) != JXL_DEC_SUCCESS ||
        JxlDecoderSetInput(d, input.data, input.size) != JXL_DEC_SUCCESS) return 0;
    JxlDecoderCloseInput(d);

    JxlBasicInfo info{};
    std::unique_ptr<Scanlines> rows;
    const JxlPixelFormat rgba{4, JXL_TYPE_UINT8, JXL_NATIVE_ENDIAN, 0};
    for (;;) {
        switch (JxlDecoderProcessInput(d)) {
            case JXL_DEC_BASIC_INFO: {
                if (JxlDecoderGetBasicInfo(d, &info) != JXL_DEC_SUCCESS) return 0;
                const int64_t size = dimensions(info.xsize, info.ysize);
                if (!target || !size) return size;
                if (!target->fits(info.xsize, info.ysize)) return 0;
                budget.allowModularPlanes(info);
                break;
            }
            case JXL_DEC_COLOR_ENCODING: {
                JxlColorEncoding srgb{};
                srgb.color_space = info.num_color_channels == 1 ? JXL_COLOR_SPACE_GRAY : JXL_COLOR_SPACE_RGB;
                srgb.white_point = JXL_WHITE_POINT_D65;
                srgb.primaries = JXL_PRIMARIES_SRGB;
                srgb.transfer_function = JXL_TRANSFER_FUNCTION_SRGB;
                srgb.rendering_intent = JXL_RENDERING_INTENT_RELATIVE;
                if (JxlDecoderSetOutputColorProfile(d, &srgb, nullptr, 0) != JXL_DEC_SUCCESS) return 0;
                break;
            }
            case JXL_DEC_NEED_IMAGE_OUT_BUFFER: {
                if (!target || rows) return 0;
                rows = std::make_unique<Scanlines>(info.xsize, info.ysize, target->info,
                                                   target->pixels, info.alpha_bits != 0);
                const auto callback = [](void* opaque, size_t x, size_t y, size_t n, const void* bytes) {
                    static_cast<Scanlines*>(opaque)->write(x, y, n, static_cast<const uint8_t*>(bytes));
                };
                if (JxlDecoderSetImageOutCallback(d, &rgba, callback, rows.get()) != JXL_DEC_SUCCESS) return 0;
                break;
            }
            case JXL_DEC_FULL_IMAGE:
                return rows && rows->complete() ? dimensions(info.xsize, info.ysize) : 0;
            default:
                return 0;
        }
    }
}
