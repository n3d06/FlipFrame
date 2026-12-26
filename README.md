# FlipFrame

Widget ảnh cho màn hình chính Android (9 trở lên), nhẹ và mượt.

- Mỗi widget chứa tối đa 10 ảnh, vuốt lên hoặc xuống để lật
- Chạm để xem ảnh to: phóng to, xoay, vuốt ngang đổi ảnh, kéo dọc để đóng
- Sửa ảnh: căn khung, xoay, xóa, kéo để đổi thứ tự
- Không cần quyền nào: chọn ảnh bằng trình chọn của Android, app chỉ giữ bản sao của ảnh đã chọn

## Cài đặt

Build rồi cài APK, mở app và bấm **Thêm vào màn hình chính**. Cũng có thể nhấn giữ màn hình chính, chọn Tiện ích rồi tìm "FlipFrame".

## Build

Cần JDK 17 trở lên và Android SDK 36.

```
./gradlew assembleRelease
```

APK nằm ở `app/build/outputs/apk/release/`, được ký bằng khóa debug của máy build.
