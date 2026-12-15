
# Kiểm toán theo tác vụ · f70c0171

Bản export chạy thật với HTTP, SSE và phiên giả. Xem [cặp ảnh](verification.md). Kiểm tra mã bổ sung cho lỗi mạng, push và quyền. P0 chặn tác vụ hoặc mất dữ liệu nghiêm trọng, P1 rào cản lớn, P2 ma sát, P3 chi tiết. Không có dữ liệu tần suất.

|Ca và cách tái hiện|Bằng chứng, hệ quả, nguyên nhân trong web/src|Mức và độ tin cậy|Tiêu chí nghiệm thu|
|---|---|---|---|
|J1 mở mới → bỏ qua → đăng nhập → chọn ứng dụng → Chat|Intro và SignIn có ví dụ, chính sách, lối bỏ qua. Khi chờ boot chỉ có hình trong shell/Shell.|P2 cao, mã|Có trạng thái tải được đặt tên. Hủy và sai state vẫn về màn đăng nhập.|
|J2a gửi hai dòng → nhập Draft 2 → Open Todo → Back|Cả hai kích thước trả textarea rỗng, focus BODY. ChatScreen giữ draft và cuộn bên trong panel bị tháo bởi Shell. Mất nội dung đang soạn.|P1 cao|Giữ nháp, vị trí đọc và tiêu điểm kết quả trong phiên, không chuyển sang hội thoại khác.|
|J2b mở danh sách ứng dụng từ Chat|ChatAppsSheet chỉ có prompt và Store. Tên ứng dụng không mở danh sách. ChatEmptyState dùng cùng hình thức cho gửi ngay và điền nháp.|P2 cao, DOM và mã|Từ sheet mở được ứng dụng đã cài, nút có tên và lời nhắc gửi ngay có dấu hiệu phân biệt.|
|J2c hết lượt ở 667×375 với 7 ứng dụng|Ảnh quota, khối cảnh báo cao hơn phần trống, tab đè lên Upgrade, mất ô nhập.|P1 cao|Vẫn cuộn được cảnh báo, thấy nút và ô nhập.|
|J3 tìm Store → chi tiết → cài → My apps → mở hoặc gỡ|Ảnh apps, biểu tượng ở AppsScreen khác Store. Hành động Open lặp tên, đối tượng chỉ là mô tả.|P2 vừa, rủi ro nhận nhầm là giả thuyết|Cùng biểu tượng, tên thao tác có ứng dụng, menu gỡ vẫn tách riêng.|
|J4a mở ứng dụng → cuộn danh sách → sửa → hủy|Nút nổi DetailChrome đè dữ liệu khi cuộn, thấy rõ phía sau editor Coffee. Tác vụ sát biên cuộn bị axe báo target-size trên Todo và Shopping dù hộp thực 44 và 48 px.|P2, đã đo lại ở bảy kích thước|Thanh trên không phủ dữ liệu. Khi focus thấy đủ nút, mở được hộp thoại. [Đã xác minh](verification.md).|
|J4b Expenses → Coffee → 0|Ảnh zero, Save mờ, không có lý do, ExpenseEditorSheet và IncomeSheet chỉ kiểm tra toàn bản ghi.|P1 cao|Thông báo ngay tại trường, liên kết ARIA, sửa 45000 lưu được, không thay quy tắc tiền.|
|J4c chọn tháng Journal hoặc Expenses|axe báo thiếu aria-level ở MonthSwitcher/FadeSwap.|P1 cao|Tiêu đề cấp 2 duy nhất cho kỳ đang xem.|
|J4e xóa chi → Undo gặp lỗi|Trước sửa, 500 khi POST restore làm mất lựa chọn khôi phục. Thông báo chung chỉ thử lại khi lỗi tải dữ liệu.|P1, đã sửa trên web ngày 15/12|Thử lại có kiểm ID và kỳ. Không tạo bản sao khi mất phản hồi. [Bằng chứng](verification.md).|
|J5 Profile → tùy chọn, gói, Activity → mục nguồn → về|Profile, Billing, Activity có đường đi sẵn. Kiểm thêm dialog ở chiều cao ngắn vì Dialog để overflow-visible.|P2 vừa, suy luận|Nội dung dài cuộn được, Escape không xác nhận thay người dùng.|
|J6 mở lại → ngắt mạng → xem, thử ghi → kết nối|OfflineNote nằm trong thanh bị ẩn khi có bàn phím. Nút gửi chính nghỉ, prompt gửi ngay trong ChatAppsSheet thiếu điều kiện online.|P1 cao, mã|Thấy lý do ngay cả khi soạn, không gửi từ gợi ý, phục hồi khi online.|

## Phạm vi

- J4 Todo thêm, lọc, hoàn tất, hạn, xóa. Notes tìm theo chữ và thẻ, xem hai ghi chú cùng tiền tố, sửa nội dung dài. Reminders theo ngày, giờ, lặp và lần kế. Shopping theo quầy, chọn, sửa, xóa và dọn mục đã mua. Habits hôm nay, tuần, tạm dừng và chỉnh ngày. Journal theo tháng, xu hướng và sửa. Expenses theo kỳ, thu, chi, ngân sách, tài sản, khoản vay, quỹ và mục tiêu. Trạng thái đã chạy phân biệt ở verification.
- Tệp điều phối nằm trong shell, bộ điều khiển từng ứng dụng trong apps, giao diện chung ở platform/ui. Trang duy nhất app/page, hash do router và navigation đọc, tab replace, chi tiết push, cold Back về Chat. Click push qua swHandlers, mở lại plugin cùng route bằng visit. Đổi phiên dừng controller, bỏ thẻ và dọn snapshot. SSE POST có mã lượt, kết thúc done/error. Bản hiện tại dùng controller và IndexedDB 7 ngày, không có TanStack Query. Hướng dẫn Vercel cũ khác quy trình Cloudflare thủ công. Không đổi static export, entitlement, push, API, nguồn token hoặc giao dịch thật.
- Nhận xét chủ quan riêng. Hình minh họa giúp nhận diện phần giới thiệu, nhưng dùng bảy hình cùng nhân vật làm tín hiệu phân biệt ứng dụng yếu hơn biểu tượng ổn định. Không kết luận về sở thích hay tỷ lệ hoàn thành.

**J4d · P1, cao.** Mở sheet từ dấu cộng và nhấn Tab. Trước sửa, Vaul để focus ở nút mở và bàn phím đi qua cả ô nhập lẫn các tab nền trước khi vào sheet. Áp dụng [mẫu dialog của WAI](https://www.w3.org/WAI/ARIA/apg/patterns/dialog-modal/) cho platform/ui/Sheet. Khi mở cần đặt focus trong panel, không tự bật bàn phím, Escape trả về nút mở, chọn prompt vẫn đưa focus tới ô soạn.
