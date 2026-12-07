# Scan Tài Liệu – app Android chụp tài liệu thành PDF

Bản 1.0.0 (bản đầu). Các chỗ ghi **[GIẢ ĐỊNH]** là lựa chọn tạm, bạn có thể đổi.

## Tính năng
| Yêu cầu | Cách làm |
|---|---|
| Chụp nhiều trang, lấy ảnh từ thư viện | Trình quét tài liệu ML Kit của Google (chạy trên máy, không gửi ảnh lên mạng) |
| Căn mép giấy **tự động** | ML Kit tự nhận khung giấy và nắn phối cảnh |
| Căn mép **thủ công** | Trong màn hình xem lại của trình quét bấm **Cắt** để kéo 4 góc |
| Tự xoay trang ngay ngắn | (1) nhận dạng chữ ở 4 hướng để xoay 0/90/180/270°; (2) đo góc dòng chữ để làm thẳng nghiêng nhỏ ±8°. Có nút xoay tay và có thể tắt "Tự làm thẳng" |
| Chế độ màu | **Ảnh gốc** / **Làm trắng** (nền trắng, chữ đậm, giữ màu) / **Đen trắng**; thanh **Độ trắng** chỉnh mức |
| Không xóa con dấu, dấu giáp lai | Trước khi làm trắng, app tìm vùng có màu (đỏ, hồng, tím, xanh…) và giữ nguyên màu; chỉ phần xám/đen mới bị làm trắng. Dấu giáp lai ở mép trang cũng được giữ |
| Xuất PDF | PDF nhiều trang khổ A4, ảnh JPEG ~200 dpi, lưu vào **Download/ScanTaiLieu** (thư mục riêng) |
| Giữ nguyên ảnh gốc | Ảnh sau khi chụp được sao chép nguyên vẹn vào bộ nhớ riêng của app; mọi chỉnh sửa chỉ áp dụng khi hiển thị/xuất, không ghi đè ảnh gốc. App không sửa/xóa ảnh trong thư viện của bạn |

Yêu cầu máy: Android 8.0 trở lên, có Google Play services, RAM ≥ 1,7 GB (giới hạn của ML Kit).

## Cấu trúc
```
app/src/main/java/vn/appscan/scanner/
  core/DocEnhancer.kt     – lõi xử lý ảnh (làm trắng giữ con dấu, làm thẳng, xoay)
  core/PdfJpegWriter.kt   – ghi PDF nhúng JPEG
  MainActivity.kt         – giao diện
  ImagePipeline.kt, OrientationDetector.kt, PdfSaver.kt, Page.kt
app/src/test/...          – kiểm thử lõi (ảnh mẫu có con dấu đỏ, dấu giáp lai, chữ ký xanh)
.github/workflows/build.yml – tự build APK + AAB trên GitHub
scripts/tao-khoa-ky.sh    – tạo khóa ký phát hành
docs/                     – chính sách quyền riêng tư, nội dung trang CH Play, ảnh biểu tượng
```

## Build
**Cách 1 – GitHub Actions (không cần cài gì):** đưa thư mục này lên một repo GitHub riêng tư → tab *Actions* → chạy *Build APK + AAB* → tải `apk-cai-thu` (cài thử) và `aab-ch-play` (nộp CH Play).

**Cách 2 – Android Studio:** File › Open thư mục này → đợi đồng bộ → Run (cài thẳng vào điện thoại) hoặc Build › Generate Signed App Bundle.

**Cách 3 – dòng lệnh:** cần JDK 17+ và Android SDK 36: `./gradlew assembleDebug bundleRelease`.

## Ký bản phát hành
1. Chạy `scripts/tao-khoa-ky.sh` (cần `keytool` có sẵn trong JDK/Android Studio). Script tạo `upload-keystore.jks` + `keystore.properties`, không ghi đè nếu đã có.
2. **Cất giữ** 2 file này + mật khẩu ở nơi an toàn (USB, Google Drive cá nhân). Không đưa lên GitHub (đã có trong `.gitignore`).
3. Build bằng GitHub: vào *Settings › Secrets and variables › Actions*, tạo 4 secret: `SIGNING_KEYSTORE_BASE64` (chuỗi base64 script in ra), `SIGNING_STORE_PASSWORD`, `SIGNING_KEY_ALIAS` (= `upload`), `SIGNING_KEY_PASSWORD`.

## Đưa lên CH Play (bạn tự làm bằng tài khoản Gmail của mình)
1. Đăng ký tài khoản nhà phát triển tại https://play.google.com/console (phí một lần 25 USD, xác minh danh tính).
2. Tạo ứng dụng → bật **Play App Signing** (mặc định) → tải file `.aab` lên.
3. Tài khoản **cá nhân** tạo sau 13/11/2023 phải chạy **thử nghiệm kín ≥ 12 người trong 14 ngày liên tục** trước khi được phát hành chính thức.
4. Điền: chính sách quyền riêng tư (dùng `docs/chinh-sach-quyen-rieng-tu.html`, đăng lên Google Sites/GitHub Pages để có URL), mục *An toàn dữ liệu*, phân loại nội dung, đối tượng (không nhắm trẻ em), nội dung trang (`docs/store/noi-dung-ch-play.md`), biểu tượng 512×512 và ảnh nổi bật 1024×500 trong `docs/store/`, ít nhất 2 ảnh chụp màn hình.
5. **[GIẢ ĐỊNH]** Mã ứng dụng `vn.appscan.scanner` và tên "Scan Tài Liệu": đổi trong `app/build.gradle.kts` / `strings.xml` **trước** lần tải lên đầu tiên; sau đó không đổi được mã ứng dụng.
6. Mỗi lần cập nhật: tăng `versionCode` trong `app/build.gradle.kts`.

## Giới hạn đã biết
- Chưa build/chạy thử trên thiết bị thật trong môi trường phát triển (máy chủ không truy cập được kho Google). Lõi xử lý ảnh + PDF đã qua kiểm thử tự động; phần giao diện đã kiểm tra biên dịch với API Android.
- Tự xoay theo hướng chữ hoạt động tốt nhất với chữ Latinh (tiếng Việt có dấu vẫn nhận được). Trang ít chữ có thể không tự xoay → dùng nút xoay.
- Con dấu/chữ ký màu quá nhạt hoặc mực đen sẽ được xử lý như chữ thường (vẫn giữ, nhưng thành xám/đen).
- Phiên làm việc chưa lưu khi tắt hẳn app.
