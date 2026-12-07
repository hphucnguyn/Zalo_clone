# Checklist nghiệm thu CHAT

Rà soát ngày **07/12/2026**. Trong 11 tiêu chí, **3** có chức năng cơ bản, **4** còn thiếu trong luồng sử dụng và **4** chưa gửi được dữ liệu.

Các ô đã đánh dấu ghi nhận phần triển khai hoặc kiểm thử tự động đã xác nhận trong lần rà soát.

## P2P

- [x] Mở hội thoại 1–1 và gửi tin chữ qua TLS. Server lưu tin kể cả khi người nhận offline.
- [ ] Đồng bộ danh sách hội thoại từ server để bên nhận thấy cuộc chat mới, kể cả khi chưa từng mở chat với người gửi hoặc đang dùng máy mới.
- [ ] Giữ hội thoại đang chọn khi danh sách cập nhật do có tin mới.

## Group

- [x] Client tạo nhóm và gửi yêu cầu thêm thành viên. Server chuyển tin cho thành viên và xử lý xóa thành viên hoặc rời nhóm.
- [ ] Lưu và đồng bộ nhóm để nhóm mới xuất hiện ở máy thành viên và vẫn mở được khi đăng nhập lại.
- [ ] Xử lý `CONVERSATION_UPDATED` và `SYSTEM` ở client. Hiện danh sách thành viên theo dữ liệu server.

## File

- [x] Mở hộp chọn tệp và hiện tên tệp đã chọn.
- [ ] Upload tệp, tạo tin đính kèm sau khi upload thành công và cho thành viên hội thoại tải về.
- [ ] Nghiệm thu gửi và tải lại từ lịch sử trong chat 1–1 và nhóm. Đối chiếu SHA-256 của tệp nhận với tệp gốc.

## Emoji

- [x] Chọn từ bảng 20 emoji và gửi dưới dạng Unicode cùng tin chữ.
- [ ] Bổ sung bảng chọn theo nhóm, hiển thị bằng ảnh và hiển thị cỡ lớn cho tin chỉ có 1–3 emoji theo đặc tả.
- [ ] Kiểm tra tin có emoji ở máy nhận và khi mở lại lịch sử.

## History

- [x] Lưu tin trong PostgreSQL, phân trang phía server và lưu cache SQLite phía client.
- [ ] Tách tải tin cũ (`beforeId`) khỏi đồng bộ tin mới (`afterId`). Tải hết các trang tin bị bỏ lỡ và bật nút tải cũ theo kết quả phân trang tin cũ.
- [ ] Đọc cache bất đồng bộ ở các điểm hiển thị dùng `ChatClient.messages()` để giao diện không phải chờ SQLite.
- [ ] Nghiệm thu với hơn 50 tin cũ và hơn 50 tin bỏ lỡ khi offline. Kiểm tra đúng thứ tự, đủ tin và không trùng.

## Image

- [x] Mở hộp chọn ảnh từ máy.
- [ ] Gửi ảnh qua luồng đính kèm. Ở máy nhận, hiện ảnh thu nhỏ và cho mở xem lớn trong chat.

## Video

- [x] Mở hộp chọn clip từ máy.
- [ ] Gửi clip qua luồng đính kèm. Ở máy nhận, hiện khung xem trước và phát hoặc tạm dừng video ngay trong chat.

## Sound

- [x] Có nút mic hiển thị thông báo đang phát triển.
- [ ] Ghi âm, dừng ghi và gửi bản ghi qua luồng đính kèm. Ở máy nhận, phát hoặc tạm dừng âm thanh trong chat.

## State

- [x] Có trạng thái online/offline và dấu đã gửi, đã nhận, đã xem cho tin trực tiếp.
- [ ] Đánh dấu đã xem sau khi tin từ lịch sử hiển thị. Khôi phục trạng thái tin khi mở lại ứng dụng.
- [ ] Nghiệm thu online/offline và trạng thái tin bằng hai client, gồm trường hợp người nhận mở tin đã gửi lúc offline.

## Time

- [x] Dùng `sentAt` từ server. Bong bóng hiện `HH:mm`, danh sách hội thoại phân biệt hôm nay, hôm qua và ngày cũ.
- [ ] Hiện mốc phân cách theo ngày trong khung chat. Kiểm tra với tin trực tiếp và tin tải từ lịch sử.

## Sender

- [x] Tin chữ nhận có tên và avatar chữ cái. Tin gửi và nhận được căn trái/phải theo `senderId`.
- [ ] Hiện ảnh đại diện theo kịch bản nghiệm thu. Kiểm tra người gửi và vị trí bong bóng trong chat 1–1 và nhóm.

## Kết quả kiểm thử

- [x] Maven build thành công, **19/19 test tự động đạt**, gồm TLS, chat 1–1, phát tin nhóm, phân trang lịch sử, cache SQLite và mã hóa emoji.
- [ ] Chạy nghiệm thu với nhiều client JavaFX và PostgreSQL thật. Bộ test luồng chat phía server hiện dùng kho dữ liệu trong bộ nhớ.

Tham chiếu [kịch bản kiểm thử](TEST_PLAN.md) và [đặc tả nghiệp vụ](BUSINESS_SPEC.md).
