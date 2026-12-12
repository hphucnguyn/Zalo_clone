# Vị trí mã nguồn của 11 tiêu chí Chat

Tài liệu này đối chiếu 11 tiêu chí với các file và hàm đang triển khai. Xem các ca nghiệm thu trong [CHAT_CHECKLIST.md](CHAT_CHECKLIST.md).

[P2P](#1-p2p) · [Group](#2-group) · [File](#3-file) · [Emoji](#4-emoji) · [History](#5-history) · [Image](#6-image) · [Video](#7-video) · [Sound](#8-sound) · [State](#9-state) · [Time](#10-time) · [Sender](#11-sender)

## Điểm vào chung

- **Giao diện JavaFX** được khai báo trong `main.fxml`. `ClientMain.showMainScreen()` nạp màn hình, `MainController.initialize()` nối các nút và danh sách với `ChatController`. [main.fxml][main-fxml] · [ClientMain.java][client-main] · [MainController.java][main-controller]
- **Giao thức TLS** đi qua `TcpClient.connect()` và `TcpClient.send()`. `ChatServer` ánh xạ từng loại gói tin đến handler, còn `MessageType` khai báo tên các gói tin dùng chung. [TcpClient.java][tcp-client] · [ChatServer.java][chat-server] · [MessageType.java][message-type]

## 1. P2P

- **Mở chat 1–1** từ `MainController.openDirect()`. `ChatClient.openDirect()` gửi `OPEN_DIRECT`, sau đó server tìm hoặc tạo hội thoại qua `ConversationRepository.findOrCreateDirect()`. [MainController.java][main-controller] · [ChatClient.java][chat-client] · [ConversationHandler.java][conversation-handler] · [ConversationRepository.java][conversation-repository]
- **Gửi tin chữ** từ `ChatController.send()` qua `ChatClient.sendText()`. Server lưu tin trong `MessageRepository.insertText()` rồi `ChatHandler.broadcast()` chuyển tin cho các phiên đang kết nối. Người nhận offline tải lại từ lịch sử. [ChatController.java][chat-controller] · [ChatClient.java][chat-client] · [MessageService.java][message-service] · [MessageRepository.java][message-repository] · [ChatHandler.java][chat-handler]
- **Hội thoại mới tự xuất hiện** nhờ `ChatClient.handlePacket()` và `refreshConversations()`. `MainController.applyConversations()` giữ hội thoại đang chọn khi danh sách cập nhật. [ChatClient.java][chat-client] · [MainController.java][main-controller]

## 2. Group

- **Chọn bạn và tạo nhóm** trong `CreateGroupDialog.show()`. Hộp thoại lấy danh sách từ `FriendClient.friends()` và gửi các ID đã chọn qua `ChatClient.createGroup()`. [CreateGroupDialog.java][create-group] · [FriendClient.java][friend-client] · [ChatClient.java][chat-client]
- **Lưu nhóm và thành viên ban đầu** qua `GroupHandler.create()`, `GroupService.create()` và `ConversationRepository.createGroup()`. Repo ghi nhóm, trưởng nhóm và các thành viên trong cùng một giao dịch. [GroupHandler.java][group-handler] · [GroupService.java][group-service] · [ConversationRepository.java][conversation-repository]
- **Thêm, xóa, rời nhóm và đồng bộ danh sách** được xử lý tại `GroupHandler`. `MainController.updateInfoPanelData()` hiển thị thành viên và vai trò. Tin nhắn nhóm dùng chung `ChatHandler.broadcast()`. [GroupHandler.java][group-handler] · [GroupService.java][group-service] · [MainController.java][main-controller] · [ChatHandler.java][chat-handler]

## 3. File

- **Chọn, gửi, tải và mở tệp**. `MainController.handleSendFile()` mở hộp chọn tệp. `ChatController.sendAttachment()`, `downloadFile()` và `openFile()` điều khiển giao diện, bao gồm tiến trình và nút hủy. `MessageCell.messageContent()` dựng bong bóng đính kèm. [MainController.java][main-controller] · [ChatController.java][chat-controller] · [MessageCell.java][message-cell]
- **Truyền theo từng phần và kiểm tra SHA-256** trong `AttachmentClient.upload()`, `download()` và `AttachmentHandler.begin()`, `append()`, `finish()`, `download()`. `AttachmentClient.saveDownload()` xử lý trùng tên khi lưu tệp. [AttachmentClient.java][attachment-client] · [AttachmentHandler.java][attachment-handler] · [FileDigests.java][file-digests]
- **Lưu và tải lại từ lịch sử** qua `MessageRepository.insertFile()`, `findPage()` và `findFileForMember()`. Metadata dùng chung nằm trong `AttachmentDto`. [MessageRepository.java][message-repository] · [AttachmentDto.java][attachment-dto]

## 4. Emoji

- **Bảng chọn sáu nhóm** nằm ở `EmojiPicker.show()`. `MainController.handleInsertEmoji()` chèn Unicode vào ô soạn tin và dùng luồng gửi tin chữ. [EmojiPicker.java][emoji-picker] · [MainController.java][main-controller]
- **Hiển thị bằng ảnh PNG** qua `MessageCell.messageContent()` và `EmojiImages.message()`. `EmojiImages` tách cụm Unicode để xử lý emoji ghép và hiện cỡ lớn khi tin chỉ có 1–3 emoji. [MessageCell.java][message-cell] · [EmojiImages.java][emoji-images] · [Bộ ảnh Twemoji][emoji-assets]

## 5. History

- **Tải tin cũ theo `beforeId`** bắt đầu tại `ChatController.loadOlder()` và `ChatClient.loadOlderMessages()`. `ChatController.updateOlderAvailability()` cập nhật nút tải cũ. [ChatController.java][chat-controller] · [ChatClient.java][chat-client]
- **Đồng bộ tin bỏ lỡ theo `afterId`** do `ChatClient.syncNewMessages()` và `fetchMissedMessages()` tải lần lượt các trang. `HistoryHandler.handle()`, `MessageService.history()` và `MessageRepository.findPage()` xử lý phân trang PostgreSQL. [ChatClient.java][chat-client] · [HistoryHandler.java][history-handler] · [MessageService.java][message-service] · [MessageRepository.java][message-repository]
- **Cache SQLite** nằm trong `MessageCache.loadRecent()`, `saveHistoryPage()` và `loadHistoryCheckpoint()`. `ChatClient.mergeMessage()` ghép tin theo ID để giữ thứ tự và tránh trùng. [MessageCache.java][message-cache] · [cache-schema.sql][cache-schema] · [ChatClient.java][chat-client] · [schema.sql][server-schema]

## 6. Image

- **Chọn và gửi ảnh JPG, PNG, GIF** qua `MainController.handleSendImage()` và `ChatController.sendAttachment()` với loại `IMAGE`. [MainController.java][main-controller] · [ChatController.java][chat-controller] · [AttachmentKind.java][attachment-kind]
- **Ảnh thu nhỏ và xem ảnh lớn**. Server tạo thumbnail trong `MediaThumbnails.prepare()` và trả qua `AttachmentHandler.preview()`. Client hiện thumbnail trong `MessageCell.mediaPreview()` và mở ảnh gốc trong `ChatController.showImage()`. [MediaThumbnails.java][media-thumbnails] · [AttachmentHandler.java][attachment-handler] · [MessageCell.java][message-cell] · [ChatController.java][chat-controller]

## 7. Video

- **Chọn và gửi video MP4 H.264** qua `MainController.handleSendVideo()` với loại `VIDEO`. `MediaThumbnails.readVideo()` kiểm tra codec và lấy khung hình xem trước. [MainController.java][main-controller] · [AttachmentKind.java][attachment-kind] · [MediaThumbnails.java][media-thumbnails]
- **Xem trước, phát và tạm dừng trong chat**. `MessageCell.mediaPreview()` hiển thị ảnh xem trước, `ChatController.displayMedia()` mở trình phát, và `InlineMediaPlayer.play()`, `togglePlayback()` điều khiển phát lại. [MessageCell.java][message-cell] · [ChatController.java][chat-controller] · [InlineMediaPlayer.java][inline-player]

## 8. Sound

- **Chọn mic, ghi, dừng, đo mức tín hiệu và nghe thử** nằm ở `VoiceComposer.loadMicrophones()`, `recordOrStop()` và nút `preview`. `VoiceRecorder.Recording.capture()` thu PCM, kiểm tra tín hiệu rồi tạo WAV. [VoiceComposer.java][voice-composer] · [VoiceRecorder.java][voice-recorder]
- **Gửi và phát bản ghi** qua `VoiceComposer.sendStaged()` và luồng đính kèm loại `SOUND`. Server kiểm tra WAV trong `MediaThumbnails.verifyWave()`. Máy nhận phát hoặc tạm dừng trong `InlineMediaPlayer`. [VoiceComposer.java][voice-composer] · [ChatController.java][chat-controller] · [MediaThumbnails.java][media-thumbnails] · [InlineMediaPlayer.java][inline-player]

## 9. State

- **Online/offline** dựa vào heartbeat `PING` và phiên TLS. `PingHandler` phản hồi, `PresenceService` phát trạng thái, và `MainController.refreshPresence()` cập nhật giao diện. [TcpClient.java][tcp-client] · [PingHandler.java][ping-handler] · [PresenceService.java][presence-service] · [MainController.java][main-controller]
- **Đã gửi, Đã nhận, Đã xem** hiển thị trong `MessageCell.refreshStatus()`. `ChatController.markRenderedMessagesSeen()` gọi `ChatClient.markSeen()` khi bong bóng thực sự nằm trong vùng nhìn thấy. Server lưu biên nhận qua `MarkSeenHandler` và `ReceiptRepository`. [MessageCell.java][message-cell] · [ChatController.java][chat-controller] · [ChatClient.java][chat-client] · [MarkSeenHandler.java][mark-seen-handler] · [ReceiptRepository.java][receipt-repository]
- **Khôi phục trạng thái** bằng `ChatClient.refreshReceipts()` và `ReceiptsHandler.handle()`. Cache dùng `MessageCache.saveStatuses()` và `loadStatuses()`. [ChatClient.java][chat-client] · [ReceiptsHandler.java][receipts-handler] · [MessageCache.java][message-cache]
- **In đậm hội thoại có tin chưa xem** trong `ConversationCell.updateItem()`. `ConversationRepository.listSummaries()` lấy trạng thái và bản xem trước. Khi đã đọc hết, `MarkSeenHandler.notifyRead()` yêu cầu các phiên của cùng tài khoản cập nhật danh sách. [ConversationCell.java][conversation-cell] · [ConversationSummary.java][conversation-summary] · [ConversationRepository.java][conversation-repository] · [MarkSeenHandler.java][mark-seen-handler]

## 10. Time

- **Giờ gửi lấy từ server** trong `MessageService.sendText()` và `saveFile()`, lưu trong trường `MessageDto.sentAt`. [MessageService.java][message-service] · [MessageDto.java][message-dto]
- **Giờ và ngày trên giao diện**. `MessageCell` hiển thị `HH:mm` và tạo mốc ngày bằng `dayOf()`, `dateSeparator()`. `ConversationCell.formatTime()` hiển thị giờ hôm nay, nhãn **Hôm qua** hoặc ngày cũ. [MessageCell.java][message-cell] · [ConversationCell.java][conversation-cell]

## 11. Sender

- **Tên người gửi và vị trí bong bóng** dựa trên `MessageDto.senderId()` và `senderName()`. `MessageCell.buildSentRow()` đặt tin của mình bên phải, `buildReceivedRow()` đặt tin nhận bên trái. [MessageDto.java][message-dto] · [MessageCell.java][message-cell]
- **Ảnh đại diện người gửi** được tải bởi `AvatarClient.image()` và hiển thị qua `AvatarView`, có chữ cái khi thiếu ảnh. Người dùng đổi ảnh trong `ProfileDialog.show()` qua `AvatarClient.upload()`. [AvatarClient.java][avatar-client] · [AvatarView.java][avatar-view] · [ProfileDialog.java][profile-dialog]
- **Lưu và đồng bộ ảnh**. `AvatarHandler` kiểm tra quyền truy cập và phát cập nhật, `AvatarThumbnail` tạo ảnh chuẩn, `UserRepository.saveAvatar()` và `findChatAvatar()` đọc ghi PostgreSQL. [AvatarHandler.java][avatar-handler] · [AvatarThumbnail.java][avatar-thumbnail] · [UserRepository.java][user-repository]

[main-fxml]: zalo-client/src/main/resources/fxml/main.fxml
[client-main]: zalo-client/src/main/java/com/example/zalo/client/ClientMain.java
[main-controller]: zalo-client/src/main/java/com/example/zalo/client/ui/controller/MainController.java
[chat-controller]: zalo-client/src/main/java/com/example/zalo/client/ui/controller/ChatController.java
[tcp-client]: zalo-client/src/main/java/com/example/zalo/client/net/TcpClient.java
[chat-client]: zalo-client/src/main/java/com/example/zalo/client/service/ChatClient.java
[friend-client]: zalo-client/src/main/java/com/example/zalo/client/service/FriendClient.java
[attachment-client]: zalo-client/src/main/java/com/example/zalo/client/service/AttachmentClient.java
[avatar-client]: zalo-client/src/main/java/com/example/zalo/client/service/AvatarClient.java
[voice-recorder]: zalo-client/src/main/java/com/example/zalo/client/service/VoiceRecorder.java
[message-cache]: zalo-client/src/main/java/com/example/zalo/client/cache/MessageCache.java
[cache-schema]: zalo-client/src/main/resources/cache-schema.sql
[message-cell]: zalo-client/src/main/java/com/example/zalo/client/ui/component/MessageCell.java
[conversation-cell]: zalo-client/src/main/java/com/example/zalo/client/ui/component/ConversationCell.java
[create-group]: zalo-client/src/main/java/com/example/zalo/client/ui/component/CreateGroupDialog.java
[emoji-picker]: zalo-client/src/main/java/com/example/zalo/client/ui/component/EmojiPicker.java
[emoji-images]: zalo-client/src/main/java/com/example/zalo/client/ui/component/EmojiImages.java
[emoji-assets]: zalo-client/src/main/resources/emoji/twemoji-14.0.2-png.zip
[inline-player]: zalo-client/src/main/java/com/example/zalo/client/ui/component/InlineMediaPlayer.java
[voice-composer]: zalo-client/src/main/java/com/example/zalo/client/ui/component/VoiceComposer.java
[avatar-view]: zalo-client/src/main/java/com/example/zalo/client/ui/component/AvatarView.java
[profile-dialog]: zalo-client/src/main/java/com/example/zalo/client/ui/component/ProfileDialog.java
[message-type]: zalo-common/src/main/java/com/example/zalo/common/protocol/MessageType.java
[message-dto]: zalo-common/src/main/java/com/example/zalo/common/model/MessageDto.java
[attachment-dto]: zalo-common/src/main/java/com/example/zalo/common/model/AttachmentDto.java
[attachment-kind]: zalo-common/src/main/java/com/example/zalo/common/model/AttachmentKind.java
[conversation-summary]: zalo-common/src/main/java/com/example/zalo/common/model/ConversationSummary.java
[file-digests]: zalo-common/src/main/java/com/example/zalo/common/util/FileDigests.java
[avatar-thumbnail]: zalo-common/src/main/java/com/example/zalo/common/util/AvatarThumbnail.java
[chat-server]: zalo-server/src/main/java/com/example/zalo/server/net/ChatServer.java
[conversation-handler]: zalo-server/src/main/java/com/example/zalo/server/handler/ConversationHandler.java
[chat-handler]: zalo-server/src/main/java/com/example/zalo/server/handler/ChatHandler.java
[group-handler]: zalo-server/src/main/java/com/example/zalo/server/handler/GroupHandler.java
[attachment-handler]: zalo-server/src/main/java/com/example/zalo/server/handler/AttachmentHandler.java
[history-handler]: zalo-server/src/main/java/com/example/zalo/server/handler/HistoryHandler.java
[ping-handler]: zalo-server/src/main/java/com/example/zalo/server/handler/PingHandler.java
[mark-seen-handler]: zalo-server/src/main/java/com/example/zalo/server/handler/MarkSeenHandler.java
[receipts-handler]: zalo-server/src/main/java/com/example/zalo/server/handler/ReceiptsHandler.java
[avatar-handler]: zalo-server/src/main/java/com/example/zalo/server/handler/AvatarHandler.java
[message-service]: zalo-server/src/main/java/com/example/zalo/server/service/MessageService.java
[group-service]: zalo-server/src/main/java/com/example/zalo/server/service/GroupService.java
[presence-service]: zalo-server/src/main/java/com/example/zalo/server/service/PresenceService.java
[media-thumbnails]: zalo-server/src/main/java/com/example/zalo/server/service/MediaThumbnails.java
[conversation-repository]: zalo-server/src/main/java/com/example/zalo/server/repository/ConversationRepository.java
[message-repository]: zalo-server/src/main/java/com/example/zalo/server/repository/MessageRepository.java
[receipt-repository]: zalo-server/src/main/java/com/example/zalo/server/repository/ReceiptRepository.java
[user-repository]: zalo-server/src/main/java/com/example/zalo/server/repository/UserRepository.java
[server-schema]: zalo-server/src/main/resources/schema.sql
