# FlipFrame

Widget ảnh cho màn hình chính Android (9 trở lên), nhẹ và mượt.

- Mỗi widget chứa tối đa 10 ảnh, vuốt lên hoặc xuống để lật
- Chạm để xem ảnh to: phóng to, xoay, vuốt ngang đổi ảnh, kéo dọc để đóng
- Sửa ảnh: căn khung, xoay, xóa, kéo để đổi thứ tự, hoàn tác từng bước
- Trang chính quản lý mọi widget: chọn cỡ khi thêm, đổi tên, xóa
- Không cần quyền nào: chọn ảnh bằng trình chọn của Android, app chỉ giữ bản sao của ảnh đã chọn

## Cài đặt

Build rồi cài APK, mở app và bấm **Thêm widget**. Cũng có thể nhấn giữ màn hình chính, chọn Tiện ích rồi tìm "FlipFrame".

## Mã nguồn

Kotlin. Trang chính dùng Jetpack Compose và Material 3; widget dùng RemoteViews; trình xem và căn ảnh là view tự vẽ.

## Build

Cần JDK 17 trở lên và Android SDK 37.1.

```
./gradlew assembleRelease
```

APK nằm ở `app/build/outputs/apk/release/`, được ký bằng khóa debug của máy build.
