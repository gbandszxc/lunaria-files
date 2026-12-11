package com.github.gbandszxc.lunariafiles.data

enum class VideoPlayMode(internal val storageValue: String, val label: String) {
    Off("off", "不连播"),
    Sequential("sequential", "列表连播"),
    RepeatOne("repeat_one", "单视频循环"),
}
