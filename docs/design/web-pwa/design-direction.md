# Quyết định thiết kế · 14/12/2026

## Đề bài chung trước khảo sát

|ID|Cần nhận ra|Cần hiểu|Cần làm được|
|---|---|---|---|
|J1|Điểm bắt đầu, tình trạng đăng nhập|Quyền truy cập, bước tiếp theo|Thử lại hoặc chọn ứng dụng đầu tiên|
|J2|Việc có thể nhờ, nội dung đang nhập, kết quả|Đang xử lý hay đã tạo, bản ghi nào|Gửi một lần, kiểm tra, sửa và quay về đúng đoạn|
|J3|Ứng dụng có sẵn và đã cài|Hệ quả cài, gỡ, giới hạn|Tìm, cài, mở, hủy hoặc khôi phục khi lỗi|
|J4|Mục nào cần sửa, đơn vị, thời điểm|Tác động của thao tác và lý do lỗi|Tạo, sửa, lưu hoặc hủy, đối chiếu với danh sách|
|J5|Tài khoản, tùy chọn, thông báo|Phiên và quyền hiện tại|Mở liên kết, quay về, đổi phiên an toàn|
|J6|Đang ngoại tuyến và dữ liệu cũ|Phạm vi chỉ đọc|Đọc, nối mạng, tiếp tục|

So cùng bốn ca ở 390×844 và 1440×900. Từ hội thoại mới tìm một việc để thử. Gửi “Buy milk” xuống dòng “and check the delivery schedule”, kiểm tra kết quả “Buy milk”, mở và quay lại. Tìm Todo và đánh dấu “Buy milk” trong 12 việc. Xem Expenses tháng 12/2026, sửa “Coffee” 42000 VND thành 0, sửa lại 45000 hoặc hủy. Không đưa dữ liệu cá nhân vào mẫu.

Đánh giá từng phương án theo hoàn thành và phục hồi, hiểu bước kế và kết quả, số thao tác, đọc và tiếp cận, tầm với và bàn phím, thích ứng, chất lượng phân cấp và căn chỉnh, khả năng dùng chung. Loại cách làm chặn tác vụ hay có lỗi tiếp cận nghiêm trọng chưa khắc phục. Đếm thao tác khi cùng điểm đầu cuối. Ghi riêng rủi ro, công sức và phần chưa đo. Đây là đánh giá chuyên gia.

## Ba phương án

[Thử trực tiếp](concepts.html) bằng A/B/C, chọn Buy milk rồi Send, Open, quay về Chat, Todo, Expenses và Coffee. [Ảnh so sánh](evidence/concepts.png) đọc từng cặp mở danh sách và nhập 0 từ trái sang, điện thoại trước desktop. [Stitch riêng tư](https://stitch.withgoogle.com/projects/14681004291969403794) chỉ nhận đề giả lập và cho bảng tĩnh. Bảng đề xuất ba cách điều hướng nhưng gạch xong việc khi mới tạo, nên dùng mẫu HTML cục bộ đã chuẩn hóa để thử. Mẫu chỉ dùng chuột/phím, dữ liệu trong bộ nhớ, không mô phỏng mạng, lịch sử hệ thống hoặc đầy đủ Store. Các hàng khác Coffee chỉ là ngữ cảnh.

A đặt ứng dụng ngang hàng, danh sách toàn trang, thanh bên trên desktop. B chuyển theo chế độ ở đầu, mở chi tiết phía dưới hoặc cạnh phải để giữ ngữ cảnh. C giữ Chat làm gốc, danh sách dưới cuộc trò chuyện hoặc bên cạnh, sửa tại hàng. Cả ba thử được sửa 0 → 45000, quay về Chat và đánh dấu. Bản đang chạy giữ bốn tab theo chức năng và thanh bên từ 960, ứng dụng con nằm trong ngăn xếp. Đây là đánh giá chuyên gia có biết bản gốc, không phải thử nghiệm mù.

|Tiêu chí|Hiện tại|A|B|C|
|---|---|---|---|---|
|Hoàn thành và phục hồi|Mất nháp, lỗi 0 im lặng|Có hủy, sửa|Có hủy, còn nền|Sửa tại chỗ, dễ bị che|
|Rõ ràng|Thẻ nêu việc, prompt chưa phân biệt|Trang riêng rõ|Thấy lớp và nút về|Hai vùng hành động cạnh nhau|
|Thao tác|Open và về 2 chạm, từ Chat qua My apps tới Todo 2 trên điện thoại|2 và 1|2 và 1|2 và 1|
|Đọc, truy cập|Lỗi tiêu đề kỳ|Dòng rộng, kiểm focus khi đổi trang|Cần quản lý focus modal|Thứ tự đọc dài|
|Tầm với|Bàn phím và quota xung đột|Tab dưới dễ tới|Chuyển chế độ ở xa|Nút nổi sát trường|
|Thích ứng|Rail có đủ 7 ứng dụng|Rail tốt nhưng chỉ mẫu 2 ứng dụng|Panel bên tận dụng chiều rộng|Hai cột tốt, điện thoại phải cuộn|
|Thị giác|Nhất quán chữ, khác biểu tượng|Một trọng tâm|Phân tầng rõ nhưng nền mờ|Dày và nhiều điểm nhấn|
|Mở rộng|Store và quyền có sẵn|Không đủ chỗ 7 tab|Không đủ chỗ 7 chế độ|Khó đưa biểu mẫu dài vào hàng|

Không cộng điểm. Chưa xác minh tương phản và trợ năng đầy đủ của mẫu. Chọn trang riêng A trong khung bốn tab có sẵn, dùng sheet B cho biểu mẫu, phản hồi tại trường từ C. Chi phí thấp hơn thay router và tránh lồng lớp sửa trên lớp danh sách. Giữ đường Store khi chưa có ứng dụng. Loại lỗi mất nháp và bị che trước khi chấp nhận.

## Đặc tả nghiệm thu

1. J1–3 giữ tab dưới và safe area đến 959, rail từ 960, panel tối đa 960, văn bản Chat 760. Trạng thái tải có tên, lỗi và thử lại giữ nội dung dùng được. Ưu tiên tên đối tượng, trạng thái, hành động Open. Dùng AppTile theo cùng appId. Gợi ý gửi ngay có biểu tượng gửi. Không thêm ảnh trang trí.
2. J2 giữ nháp trong bộ nhớ theo hội thoại, không ghi xuống đĩa. Open đẩy route, Back trả tới thẻ và không bật bàn phím. Không cướp cuộn khi đọc cũ. Nhập nhiều dòng, không dùng Enter để gửi. Hết lượt phải còn đọc và mở ứng dụng ở 375 px cao.
3. J4–5 tách vùng đầu trang khỏi cuộn, lề 16, nút thường dùng tối thiểu 44. Giữ thứ bậc title, body và label từ token, số tabular, không cắt số tiền. Sheet cho tác vụ ngắn, dialog cuộn được cho xác nhận, Escape giữ thay đổi khi cần hỏi. Màu label/label2, tint cho chọn và focus, red kèm chữ khi sai, khóa lưu nếu sai. Không dùng màu đơn độc. Đối chiếu VI, EN và hai nền.
4. J6 dùng chuỗi có sẵn cho ngoại tuyến, không tạo hàng đợi. Giữ các chuyển cảnh báo trạng thái ngắn, dùng reduced motion, không thêm chuyển động khi nhận từng token. Xác minh bằng [kịch bản](verification.md).
