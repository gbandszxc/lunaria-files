# 四个 ABI 共用一份带版本的源码缓存。校验失败不会执行下载得到的 CMake 脚本。
file(SHA256 "${CMAKE_CURRENT_LIST_FILE}" manifest_hash)
string(SUBSTRING "${manifest_hash}" 0 12 revision)
get_filename_component(source "${CMAKE_CURRENT_LIST_DIR}/../../../.cxx/images-${revision}" ABSOLUTE)

function(fetch_codec repo rev sha)
    get_filename_component(name "${repo}" NAME)
    set(archive "${source}/${name}.zip")
    # CMake 自带的 libcurl 在连接中断后可能留下空文件。复用已校验的包，网络失败时单独重试。
    if(EXISTS "${archive}")
        file(SHA256 "${archive}" actual)
    endif()
    if(NOT actual STREQUAL sha)
        foreach(attempt RANGE 1 3)
            file(DOWNLOAD "https://codeload.github.com/${repo}/zip/${rev}" "${archive}"
                 TLS_VERIFY ON TIMEOUT 120 INACTIVITY_TIMEOUT 45 STATUS status)
            list(GET status 0 exit_code)
            if(exit_code EQUAL 0)
                break()
            endif()
        endforeach()
        if(NOT exit_code EQUAL 0)
            message(FATAL_ERROR "Cannot download ${repo} ${rev}: ${status}")
        endif()
        file(SHA256 "${archive}" actual)
        if(NOT actual STREQUAL sha)
            message(FATAL_ERROR "Checksum mismatch for ${repo} ${rev}: ${actual}")
        endif()
    endif()
    file(ARCHIVE_EXTRACT INPUT "${archive}" DESTINATION "${source}")
    # libjxl 将这三个依赖作为子模块引用，源码归档中相应目录为空。
    if(repo MATCHES "^google/")
        file(COPY "${source}/${name}-${rev}/" DESTINATION "${source}/libjxl-0.13.0/third_party/${name}")
    endif()
endfunction()

function(prepare_image_sources)
    file(MAKE_DIRECTORY "${source}")
    file(LOCK "${source}/download.lock" GUARD FUNCTION TIMEOUT 1200)
    if(EXISTS "${source}/ready")
        return()
    endif()
    fetch_codec(libjxl/libjxl refs/tags/v0.13.0
        8645d2382eb53a174f888224bb5ce76d5c8ed448e6440a6b7c15f1ffdf4ecf49)
    # libjxl v0.13.0 的 deps.sh 固定的提交。
    fetch_codec(google/brotli db24a98aed38a16de78cc05ca15cdd8dc2a0d92d
        737570594f4778ef0b191019b67dea7419ab0fad30f3f9ec62b3eff9fb374921)
    fetch_codec(google/highway 457c891775a7397bdb0376bb1031e6e027af1c48
        62bd24d5d3bb64ac7571ada4bd6ce1c9751db7cbbfb9309330788d47df4ad7bf)
    fetch_codec(google/skcms 96d9171c94b937a1b5f0293de7309ac16311b722
        e6dda76c35b4f5833e17a39ee5e43fd827fd447d5103e3db355898a29609a26f)
    fetch_codec(strukturag/libheif refs/tags/v1.23.7
        b41400d7e461a15b82b505681e762ee606c21a08c69e5d807ed2fe7af063d47e)
    fetch_codec(strukturag/libde265 refs/tags/v1.1.3
        2dec9b2d6c788a4d21580aa61d0d53118bf699cb3d7e1aaefb4264b5d1c5f494)
    file(TOUCH "${source}/ready")
endfunction()
prepare_image_sources()
