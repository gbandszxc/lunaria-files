# 解压测试样本

- `encrypted-headers.7z` 由 7-Zip 生成，包含 `native.txt`。内容为 `7z fixture`，密码是 `fixture-only`，文件头也经过加密。
- `encrypted-headers.rar` 取自 [libarchive v3.8.7 的 RAR5 测试样本](https://github.com/libarchive/libarchive/blob/v3.8.7/libarchive/test/test_read_format_rar5_encrypted_filenames.rar.uu)，已解 UU 编码，密码是 `password`。许可见 [libarchive COPYING](https://github.com/libarchive/libarchive/blob/v3.8.7/COPYING)。
