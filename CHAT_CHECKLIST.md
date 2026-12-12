# Checklist nghiệm thu CHAT

Rà soát lại ngày **12/12/2026**. Đã nghiệm thu 11 tiêu chí chat trên JavaFX bằng bản build sạch và schema kiểm thử riêng trên PostgreSQL 16 trong Docker.

Các ô đã đánh dấu ghi nhận phần đã triển khai hoặc đã kiểm thử trong lần rà soát.

## P2P

- [x] Mở hội thoại 1–1 và gửi tin chữ qua TLS. Server lưu tin kể cả khi người nhận offline.
- [x] Đồng bộ danh sách hội thoại từ server để bên nhận thấy cuộc chat mới, kể cả khi chưa từng mở chat với người gửi hoặc đang dùng máy mới.
- [x] Giữ hội thoại đang chọn và nội dung đang soạn khi danh sách cập nhật do có tin mới.

## Group

- [x] Chọn ít nhất hai bạn bè để tạo nhóm. Server lưu nhóm cùng các thành viên được chọn trong một giao dịch, chuyển tin và xử lý thêm, xóa hoặc rời nhóm.
- [x] Lưu và đồng bộ nhóm để nhóm mới xuất hiện ở máy thành viên và vẫn mở được khi đăng nhập lại.
- [x] Xử lý `CONVERSATION_UPDATED` và hiện thông báo `SYSTEM` khi đang mở nhóm. Hiện thành viên và vai trò theo dữ liệu server.
- [x] Trưởng nhóm có thể xóa thành viên, thành viên có thể rời nhóm. Danh sách hội thoại và thành viên cập nhật ở các phiên liên quan.

## File

- [x] Mở hộp chọn tệp và hiện tên tệp đã chọn.
- [x] Upload tệp có tiến trình và nút hủy. Tin đính kèm xuất hiện sau khi kiểm tra đủ dung lượng và SHA-256. Thành viên hội thoại tải về và mở tệp bằng ứng dụng mặc định trên máy.
- [x] Gửi, tải lại từ lịch sử trong chat 1–1 và nhóm, rồi đối chiếu SHA-256 của tệp nhận với tệp gốc. Tải lại tệp trùng tên tạo bản sao có tên riêng.

## Emoji

- [x] Chọn emoji từ sáu nhóm và gửi dưới dạng Unicode cùng tin chữ.
- [x] Hiển thị emoji bằng ảnh PNG. Tin chỉ có 1–3 emoji hiển thị cỡ lớn.
- [x] Kiểm tra emoji ghép trên máy nhận và khi mở lại lịch sử chat 1–1, chat nhóm.

## History

- [x] Lưu tin trong PostgreSQL, phân trang phía server và lưu cache SQLite phía client.
- [x] Dùng `beforeId` để tải tin cũ và `afterId` để đồng bộ toàn bộ các trang tin bỏ lỡ. Nút tải cũ cập nhật theo kết quả truy vấn tin cũ.
- [x] Nạp lịch sử và tin xem trước từ SQLite bất đồng bộ. Mốc đồng bộ chỉ tiến sau khi lưu trang tin đã tải từ server. JavaFX vẫn phản hồi khi SQLite bị khóa.
- [x] Nghiệm thu 120 tin cũ, 127 tin bỏ lỡ và 1 tin đến trực tiếp sau đăng nhập. Đủ 248 tin, đúng thứ tự và không trùng ID.

## Image

- [x] Mở hộp chọn ảnh từ máy.
- [x] Gửi ảnh JPG, PNG hoặc GIF qua luồng đính kèm. Máy nhận hiện ảnh thu nhỏ và mở ảnh lớn trong trình xem của ứng dụng.

## Video

- [x] Mở hộp chọn clip từ máy.
- [x] Gửi video MP4 H.264 qua luồng đính kèm. Máy nhận hiện khung xem trước, phát, tạm dừng và phát tiếp trong chat.

## Sound

- [x] Chọn mic, xem mức tín hiệu và nghe thử trước khi gửi bản WAV. Client báo khi đầu vào im lặng. Máy nhận có thể phát, tạm dừng và phát tiếp trong chat.

## State

- [x] Có trạng thái online/offline và hiển thị chữ **Đã gửi**, **Đã nhận**, **Đã xem** cho tin trực tiếp.
- [x] Đánh dấu đã xem khi bong bóng tin nhắn từ lịch sử nằm trong vùng nhìn thấy. Khôi phục trạng thái tin đã gửi khi mở lại ứng dụng.
- [x] Nghiệm thu online/offline bằng hai client. Tin gửi lúc người nhận offline lần lượt chuyển qua đã gửi, đã nhận và đã xem khi người nhận tải lịch sử và nhìn thấy tin.

## Time

- [x] Dùng `sentAt` từ server. Bong bóng hiện `HH:mm`, danh sách hội thoại phân biệt hôm nay, hôm qua và ngày cũ.
- [x] Hiện mốc phân cách theo ngày của `sentAt` trong khung chat. Đã kiểm tra với tin mới và tin tải từ lịch sử.

## Sender

- [x] Tin nhắn hiện tên và ảnh đại diện của người gửi. Dùng chữ cái khi tài khoản chưa có ảnh. Người dùng có thể đổi ảnh JPG hoặc PNG trong hồ sơ.
- [x] Đã kiểm tra ảnh, tên người gửi và vị trí bong bóng trong chat 1–1 và nhóm. Tin nhận ở bên trái, tin của mình ở bên phải theo `senderId`.

## Kết quả kiểm thử

- [x] Maven build thành công, **27/27 test tự động đạt**, gồm TLS, chat 1–1, nhóm tạo từ danh sách bạn bè, phân trang lịch sử, nâng cấp cache SQLite, trạng thái tin nhắn và phát hiện bản ghi im lặng.
- [x] Launcher Windows đã được thử trên checkout sạch với JAR Maven cũ thiếu `AttachmentKind` và `ConversationDto.Member`. Đã kiểm tra đăng ký, trùng số điện thoại, sai mật khẩu, đăng xuất rồi đăng nhập lại, mở chat khi cache SQLite hỏng và đăng nhập lại sau khi đường kết nối bị ngắt.
- [x] Nhóm tiêu chí P2P và Group đạt kiểm thử qua TLS trên PostgreSQL 16 trong Docker và qua ba cửa sổ JavaFX. Đã kiểm tra nhận tin đầu tiên online/offline, giữ hội thoại đang chọn, tạo nhóm, thêm/xóa thành viên, rời nhóm và mở lại hội thoại sau đăng nhập.
- [x] File và Emoji đạt kiểm thử qua TLS trên PostgreSQL 16 trong Docker và qua ba cửa sổ JavaFX. Tệp nhóm 22 MiB và các lượt tải từ lịch sử đều khớp SHA-256. Tệp `.txt` tải từ JavaFX đã mở trong Notepad.
- [x] History, Image, Video và Sound đạt kiểm thử qua TLS trên PostgreSQL 16 trong Docker và qua ba cửa sổ JavaFX. Đã đối chiếu SHA-256 của ảnh, video và bản ghi WAV, kiểm tra phát, tạm dừng, phát lại và mở lại media từ lịch sử nhóm. Ghi âm được thử với nguồn tín hiệu và nguồn im lặng giả lập.
- [x] State, Time và Sender đạt kiểm thử qua TLS trên PostgreSQL 16 trong Docker và qua hai cửa sổ JavaFX. Đã kiểm tra mở lại ứng dụng, cuộn qua lịch sử nhiều ngày, đổi ảnh bằng hộp chọn tệp và hiển thị đúng ảnh và tên trong chat 1–1 và nhóm.

Tham chiếu [kịch bản kiểm thử](TEST_PLAN.md) và [đặc tả nghiệp vụ](BUSINESS_SPEC.md).
