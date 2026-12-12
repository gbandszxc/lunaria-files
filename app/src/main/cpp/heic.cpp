#include "photo_decoder.h"
#include "scanlines.h"
#include <libheif/heif.h>
#include <algorithm>
#include <atomic>
#include <future>
#include <memory>
#include <thread>

namespace {
using Image = std::unique_ptr<heif_image, decltype(&heif_image_release)>;
using Handle = std::unique_ptr<heif_image_handle, decltype(&heif_image_handle_release)>;

// handle 自身持有上下文。并行读块时各线程仅共享只读的容器字节，不共享解析器的游标。
Handle openPhoto(Input input) {
    const auto ctx = std::unique_ptr<heif_context, decltype(&heif_context_free)>(
        heif_context_alloc(), heif_context_free);
    Handle handle(nullptr, heif_image_handle_release);
    if (!ctx) return handle;
    auto* limits = heif_context_get_security_limits(ctx.get());
    limits->max_image_size_pixels = kMaxPixels;
    limits->max_total_memory = kWorkLimit;
    heif_context_set_max_decoding_threads(ctx.get(), 2);
    const auto status = heif_context_read_from_memory_without_copy(ctx.get(), input.data, input.size, nullptr);
    if (status.code != heif_error_Ok) return handle;
    heif_image_handle* raw = nullptr;
    if (heif_context_get_primary_image_handle(ctx.get(), &raw).code == heif_error_Ok) handle.reset(raw);
    return handle;
}

struct Span {
    uint32_t skip, start, length;
};

// 旋转、镜像后，最后一块的填充可能移到左上角。libheif 1.23 的 offset
// 标记了有余边的一侧，实际丢弃的像素数取自填充后尺寸与显示尺寸之差。
Span tileSpan(uint32_t index, uint32_t tile, uint32_t edge, uint32_t offset) {
    const uint32_t padding = offset == 0 ? 0 : (tile - edge % tile) % tile;
    const uint32_t skip = index == 0 ? padding : 0;
    const uint32_t start = index == 0 ? 0 : index * tile - padding;
    return {skip, start, std::min(tile - skip, edge - start)};
}

bool decodeTile(const heif_image_handle* handle, const heif_decoding_options* options,
                const heif_image_tiling& grid, uint32_t index, Scanlines& rows) {
    const uint32_t x = index % grid.num_columns;
    const uint32_t y = index / grid.num_columns;
    heif_image* tile = nullptr;
    const auto status = heif_image_handle_decode_image_tile(handle, &tile, heif_colorspace_RGB,
        heif_chroma_interleaved_RGBA, options, x, y);
    const Image image(tile, heif_image_release);
    if (status.code != heif_error_Ok || !tile ||
        heif_image_get_width(tile, heif_channel_interleaved) != int(grid.tile_width) ||
        heif_image_get_height(tile, heif_channel_interleaved) != int(grid.tile_height)) return false;
    size_t stride = 0;
    const auto* data = heif_image_get_plane_readonly2(tile, heif_channel_interleaved, &stride);
    if (!data || stride < size_t(grid.tile_width) * 4) return false;
    const auto col = tileSpan(x, grid.tile_width, grid.image_width, grid.left_offset);
    const auto line = tileSpan(y, grid.tile_height, grid.image_height, grid.top_offset);
    for (uint32_t row = 0; row < line.length; ++row) {
        rows.write(col.start, line.start + row, col.length, data + (line.skip + row) * stride + col.skip * 4);
    }
    return true;
}

// 手机常把 HEIC 切成可独立解码的小图。逐块交给同一个缩放器，
// 跨块的目标像素会等到所有相邻块到齐才写回，接缝处也只舍入一次。
bool decodeGrid(Input input, const heif_image_handle* handle, uint32_t width, uint32_t height,
                const Target& target, heif_decoding_options* options) {
    heif_image_tiling grid{};
    if (heif_image_handle_get_image_tiling(handle, 1, &grid).code != heif_error_Ok ||
        grid.number_of_extra_dimensions || !grid.tile_width || !grid.tile_height ||
        grid.image_width != width || grid.image_height != height) return false;
    const uint64_t count = uint64_t(grid.num_columns) * grid.num_rows;
    if (count < 2 || count > 4096 ||
        grid.num_columns != 1 + (width - 1) / grid.tile_width ||
        grid.num_rows != 1 + (height - 1) / grid.tile_height) return false;

    options->num_codec_threads = 1;
    Scanlines rows(width, height, target.info, target.pixels, false);
    std::atomic<uint32_t> next{0};
    const auto decode = [&](const heif_image_handle* photo) {
        for (;;) {
            const uint32_t index = next++;
            if (index >= count) return true;
            if (!decodeTile(photo, options, grid, index, rows)) {
                next = count;
                return false;
            }
        }
    };

    // 只并行处理独立的小块。低核数和小网格避免额外创建线程。
    if (count < 12 || uint64_t(grid.tile_width) * grid.tile_height > 1024 * 1024 ||
        std::thread::hardware_concurrency() < 3) return decode(handle) && rows.complete();
    const auto worker = [&] {
        auto photo = openPhoto(input);
        return !photo || decode(photo.get());
    };
    auto first = std::async(std::launch::async, worker);
    auto second = std::async(std::launch::async, worker);
    const bool ok = decode(handle);
    return ok && first.get() && second.get() && rows.complete();
}

// 单帧 HEIC 的 RGB 中间图在 48 MP 时约为 137 MiB。常见的全范围 8 位 4:2:0
// 可直接从解码平面逐行取样。其他矩阵、位深和透明图交给 libheif 完成转换。
struct Plane {
    const uint8_t* data = nullptr;
    size_t stride = 0;

    bool bind(const heif_image* image, heif_channel channel, int width, int height) {
        data = heif_image_get_plane_readonly2(image, channel, &stride);
        return data && stride >= size_t(width) &&
               heif_image_get_bits_per_pixel(image, channel) == 8 &&
               heif_image_get_width(image, channel) == width &&
               heif_image_get_height(image, channel) == height;
    }

    const uint8_t* row(int y) const { return data + y * stride; }
};

bool decodePlanar(const heif_image_handle* handle, int width, int height,
                  const Target& target, const heif_decoding_options* options) {
    if (heif_image_handle_get_luma_bits_per_pixel(handle) != 8) return false;
    heif_colorspace space;
    heif_chroma chroma;
    if (heif_image_handle_get_preferred_decoding_colorspace(handle, &space, &chroma).code != heif_error_Ok ||
        space != heif_colorspace_YCbCr || chroma != heif_chroma_420) return false;
    heif_color_profile_nclx* nclx = nullptr;
    const auto status = heif_image_handle_get_nclx_color_profile(handle, &nclx);
    const std::unique_ptr<heif_color_profile_nclx, decltype(&heif_nclx_color_profile_free)> profile(
        nclx, heif_nclx_color_profile_free);
    if (status.code != heif_error_Ok || !nclx || !nclx->full_range_flag) return false;

    // ITU-R BT.601 / BT.709 的全范围矩阵，系数乘以 256 再取整。
    const bool bt709 = nclx->matrix_coefficients == heif_matrix_coefficients_ITU_R_BT_709_5;
    if (!bt709 && nclx->matrix_coefficients != heif_matrix_coefficients_ITU_R_BT_601_6) return false;
    const int rCr = bt709 ? 403 : 359;
    const int gCb = bt709 ? -48 : -88;
    const int gCr = bt709 ? -120 : -183;
    const int bCb = bt709 ? 475 : 454;

    heif_image* decoded = nullptr;
    const auto result = heif_decode_image(handle, &decoded, space, chroma, options);
    const Image image(decoded, heif_image_release);
    if (result.code != heif_error_Ok || !decoded ||
        heif_image_get_colorspace(decoded) != space || heif_image_get_chroma_format(decoded) != chroma) return false;
    Plane luma, cb, cr;
    if (!luma.bind(decoded, heif_channel_Y, width, height) ||
        !cb.bind(decoded, heif_channel_Cb, (width + 1) / 2, (height + 1) / 2) ||
        !cr.bind(decoded, heif_channel_Cr, (width + 1) / 2, (height + 1) / 2)) return false;

    Scanlines rows(width, height, target.info, target.pixels, false);
    auto line = std::make_unique<uint8_t[]>(size_t(width) * 3);
    for (int y = 0; y < height; ++y) {
        const uint8_t* light = luma.row(y);
        const uint8_t* blue = cb.row(y / 2);
        const uint8_t* red = cr.row(y / 2);
        for (int x = 0; x < width; ++x) {
            const int u = blue[x / 2] - 128;
            const int v = red[x / 2] - 128;
            line[3 * x] = std::clamp(light[x] + ((rCr * v + 128) >> 8), 0, 255);
            line[3 * x + 1] = std::clamp(light[x] + ((gCb * u + gCr * v + 128) >> 8), 0, 255);
            line[3 * x + 2] = std::clamp(light[x] + ((bCb * u + 128) >> 8), 0, 255);
        }
        rows.write<3>(0, y, width, line.get());
    }
    return rows.complete();
}
}  // namespace

int64_t heic(Input input, const Target* target) {
    const auto handle = openPhoto(input);
    auto* raw = handle.get();
    if (!raw) return 0;
    const int width = heif_image_handle_get_width(raw);
    const int height = heif_image_handle_get_height(raw);
    const int64_t size = dimensions(width, height);
    if (!target || !size) return size;
    if (!target->fits(width, height)) return 0;
    const auto options = std::unique_ptr<heif_decoding_options, decltype(&heif_decoding_options_free)>(
        heif_decoding_options_alloc(), heif_decoding_options_free);
    if (!options) return 0;
    options->convert_hdr_to_8bit = 1;
    const bool alpha = heif_image_handle_has_alpha_channel(raw);
    if (!alpha && decodeGrid(input, raw, width, height, *target, options.get())) return size;

    // 普通照片只取 RGB。透明图及无法逐块读取的容器由 libheif 完整处理变换。
    options->num_codec_threads = 3;
    if (!alpha && decodePlanar(raw, width, height, *target, options.get())) return size;
    heif_image* decoded = nullptr;
    const auto chroma = alpha ? heif_chroma_interleaved_RGBA : heif_chroma_interleaved_RGB;
    const auto error = heif_decode_image(raw, &decoded, heif_colorspace_RGB, chroma, options.get());
    const Image image(decoded, heif_image_release);
    if (error.code != heif_error_Ok || !decoded ||
        heif_image_get_width(decoded, heif_channel_interleaved) != width ||
        heif_image_get_height(decoded, heif_channel_interleaved) != height) return 0;
    size_t stride = 0;
    const auto* data = heif_image_get_plane_readonly2(decoded, heif_channel_interleaved, &stride);
    if (!data || stride < size_t(width) * (alpha ? 4 : 3)) return 0;
    Scanlines rows(width, height, target->info, target->pixels,
                   alpha && !heif_image_is_premultiplied_alpha(decoded));
    for (int y = 0; y < height; ++y) {
        if (alpha) rows.write(0, y, width, data + y * stride);
        else rows.write<3>(0, y, width, data + y * stride);
    }
    return rows.complete() ? size : 0;
}
