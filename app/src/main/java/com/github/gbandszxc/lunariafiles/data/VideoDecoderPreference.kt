package com.github.gbandszxc.lunariafiles.data

enum class VideoDecoderPreference(internal val storageValue: String, val label: String) {
    Smart("smart", "智能硬解+"),
    HardwareFirst("hardware", "优先硬解"),
    SoftwareFirst("software", "优先软解"),
}
