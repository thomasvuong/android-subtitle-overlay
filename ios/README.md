# Phụ đề tiếng Việt cho iPhone và iPad

App nghe bằng micro của máy và hiện lời nói thành chữ thật to, có ghi ai đang nói. Mọi thứ chạy ngay trên máy: không cần mạng, không gửi âm thanh hay chữ đi đâu.

Tác giả: Vuong Dao Nghe

## Cài bằng Apple ID miễn phí

Cần máy Mac có Xcode, cáp nối, và iPhone hoặc iPad chạy iOS 16 trở lên. Không cần cài thêm gì khác.

### Trên máy Mac, làm một lần

1. Mở Terminal, vào thư mục dự án rồi chạy lệnh dưới đây. Lệnh tải thư viện và mô hình giọng nói, khoảng 135 MB.

   ```
   ios/scripts/fetch-deps.sh
   ```

2. Mở `ios/PhuDe.xcodeproj` bằng Xcode. Nếu mở trước khi chạy bước 1, Xcode báo thiếu `SherpaOnnxC`: chạy bước 1, rồi chọn File > Packages > Reset Package Caches.
3. Vào Xcode > Settings > Accounts, bấm dấu cộng và đăng nhập Apple ID.
4. Bấm vào PhuDe ở đầu cột trái, chọn target PhuDe, mở thẻ Signing & Capabilities. Để nguyên Automatically manage signing, ở ô Team chọn tên mình có chữ (Personal Team).

### Cài vào iPhone

1. Nối iPhone với Mac bằng cáp, mở khoá và chọn Tin cậy máy tính này.
2. Bật Chế độ nhà phát triển: Cài đặt > Quyền riêng tư & Bảo mật > Chế độ nhà phát triển, rồi khởi động lại máy theo hướng dẫn. Mục này chỉ hiện sau khi iPhone đã nối với Xcode.
3. Trong Xcode, chọn iPhone ở thanh trên cùng rồi bấm nút Run (hình tam giác). Nút này cài bản Release, là bản chạy nhanh.
4. Lần đầu iPhone báo nhà phát triển chưa được tin cậy. Vào Cài đặt > Cài đặt chung > VPN & Quản lý thiết bị, chọn Apple ID của mình, bấm Tin cậy. iPhone cần có mạng ở bước này.
5. Mở app và cho phép dùng micro.

### Sau 7 ngày

Với Apple ID miễn phí, app chỉ mở được trong 7 ngày. Hết hạn thì app không mở nữa, nhưng các bản đã lưu và giọng đã nhớ vẫn còn trong máy.

Nối lại iPhone và bấm Run như trên để dùng tiếp. **Đừng xoá app trước khi cài lại**, vì xoá app là xoá luôn các bản đã lưu. Cũng phải dùng đúng Apple ID cũ và giữ nguyên Bundle Identifier.

Mỗi iPhone chỉ có được tối đa 3 app cài kiểu này cùng lúc.

## Cài bằng tài khoản nhà phát triển trả phí

Các bước giống hệt, chỉ khác là chọn Team của tài khoản trả phí. App dùng được một năm mỗi lần cài. Tài khoản này cũng gửi được app qua TestFlight: chọn Product > Archive, rồi Distribute App.

Trước khi phát hành rộng, xem phần Giấy phép: mô hình nhận tiếng Việt không cho dùng vào mục đích thương mại.

## Cách dùng

- Mở app là nghe ngay. Chữ xanh là câu đang nói, chữ trắng là câu đã xong và đã lưu.
- Kéo lên để đọc lại. Bấm “Về câu mới nhất” để theo tiếp.
- Chạm vào tên “Người 1”, “Người 2” để đổi tên. Lần sau app tự nhận ra giọng đó.
- Giữ ngón tay trên một câu, hoặc bấm “Chọn / Sửa”, để chọn, chép, dán, sửa, xoá chữ.
- “Bản mới” kết thúc cuộc nói chuyện này và bắt đầu file khác. Im lặng 10 phút thì app cũng tự sang file mới.
- Khoá màn hình hay sang app khác, app vẫn nghe. iPhone hiện chấm cam khi micro đang bật.
- Khi nối máy trợ thính hay tai nghe Bluetooth, app vẫn nghe bằng micro của iPhone.

## Không làm được trong lúc gọi điện

iPhone không cho app nào dùng micro trong lúc gọi điện. Khi có cuộc gọi, app lưu câu đang nói dở, báo lớn trên màn hình, rồi nghe lại khi cuộc gọi kết thúc. Nếu app không tự nghe lại được thì bấm “Nghe lại”.

## Bản Android có mà bản này không có

- Nút nổi và phụ đề hiện trên app khác: iOS không cho phép.
- Phụ đề cho cuộc gọi: iOS không cho phép.
- Nhận các tiếng khác và dịch: bản này chỉ có tiếng Việt.
- Sửa câu bằng Whisper.

File lưu của hai bản có cùng định dạng.

## Dành cho người sửa mã

| Thư mục | Nội dung |
|---|---|
| `CaptionCore` | Phân biệt người nói, lưu file, sửa chữ. Viết lại từ mã Java, cho cùng kết quả |
| `CaptionEngine` | Nhận giọng nói với sherpa-onnx, và lệnh `caption-harness` để thử trên Mac |
| `App` | Giao diện SwiftUI và test bấm nút |
| `scripts` | Tải thư viện và mô hình, tạo âm thanh thử, tạo dữ liệu so với Android |

```
swift test --package-path ios/CaptionCore
ios/scripts/make-test-audio.sh /tmp/talk.wav
swift run -c release --package-path ios/CaptionEngine caption-harness "$PWD/ios/App/Models/sherpa_vi" /tmp/talk.wav
TEST_RUNNER_CAPTION_AUDIO=/tmp/talk.wav xcodebuild test -project ios/PhuDe.xcodeproj -scheme PhuDe -destination 'platform=iOS Simulator,name=<tên máy>'
```

`caption-harness --fast` không chờ theo tốc độ nói nên không phân biệt đúng người nói.

Bản Debug nhận các tham số `-testAudio <file>`, `-resetData YES`, `-testInterrupted YES`, `-testDenied YES`. Bản Release không có.

Thư mục `App/Sources` và `App/UITests` tự đồng bộ với Xcode: thêm file vào thư mục là đủ, không phải sửa project.

## Giấy phép

- Mã của app: GPLv3, như bản Android.
- sherpa-onnx và mô hình giọng nói 3D-Speaker CAM++: Apache 2.0.
- Mô hình tiếng Việt hynt/Zipformer-30M-RNNT-6000h: CC BY-NC-ND 4.0, **không dùng cho mục đích thương mại**.
- Silero VAD: MIT.
