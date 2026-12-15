
# Nhật ký theo nhóm

0. Đã chạy bản gốc f70c0171, ghi ảnh, so sánh phương án và điều tra J1–J6. Tiếp theo kiểm khung dùng chung, điều hướng, Chat, các nhóm ứng dụng rồi chạy lại toàn bộ gate.

1. Đã sửa DetailChrome, MonthSwitcher, FadeSwap, Dialog, Sheet và trạng thái khởi động Shell. Tiếp theo đo vùng cuộn, tiêu điểm khi đóng và J2.

2. ChatController, ChatScreen và ChatBubble giữ vị trí theo lượt xem, ChatAppsSheet mở ứng dụng, ChatEmptyState đánh dấu gửi, giới hạn khối hết lượt. Chờ kiểm Open, Back, logout và quota trên export.

3–5. AppsScreen dùng AppTile như Store và tên đầy đủ, các danh sách dùng khung mới. InsetTextField đọc lỗi và ExpenseEditorSheet, IncomeSheet dùng chung amountValid. Chờ kiểm 320 px, nhập 0, lỗi mạng, khôi phục và chuyển nền.

6. Journal và Expenses chia sẻ tiêu đề kỳ. Đã kiểm offline có cache bằng service worker, thấy controller từ chối ghi. Bổ sung disabled trực tiếp trên Todo và Shopping. Thử phóng chữ phát hiện chiều cao cố định không đủ, đã đo lại tab và accessory, cho số tiền xuống hàng. Tiếp theo kiểm lại bố cục và các gate.

7. Kiểm Tab phát hiện focus còn ở nền khi mở sheet. Sửa tại Sheet dùng chung và chạy lại chuỗi Tab, Shift+Tab, Escape, chọn prompt và các gate.

8. Đã sửa cảnh báo target-size ở thanh tác vụ PluginScaffold, giữ SnackbarHost trên thanh khi nhãn xuống dòng. [Kết quả kiểm tra](verification.md) gồm axe, các lần ghi, xóa và hoàn tác trên máy chủ thử.

9. Ngày 15/12 đã bổ sung Thử lại cho Undo khoản chi tại ExpensesController và ExpensesRoute. Giữ dữ liệu DELETE trong vòng đời của hành động và dùng thông báo có sẵn. Kiểm cả lỗi trước ghi và mất phản hồi sau ghi.

## Kết quả cuối

|Nhóm|Trạng thái|Phụ thuộc và giới hạn|
|---|---|---|
|Khung, sheet, dialog, tiêu đề kỳ|Đã sửa, đo focus và reflow|Dùng DOM, Vaul, ResizeObserver. Còn đánh giá thiết bị thật và chữ cực lớn.|
|Chat, gợi ý, thẻ, chuyển ứng dụng|Đã sửa, chạy lại hai engine|Lưu trong RAM cùng hội thoại. Đổi hội thoại, thoát hoặc tải lại không giữ nháp. SSE và API giữ nguyên.|
|Intro, SignIn, First Apps|Giữ giao diện, thêm tên cho chờ boot|Đã chạy redirect giả và cài cặp mặc định. Google thật ngoài phạm vi.|
|Store và My apps|Đã sửa tên, mô tả, biểu tượng và mật độ|Đã kiểm lỗi, retry, mở, hủy gỡ, giới hạn gói. Không thay cài đặt thật.|
|Todo và Shopping|Đã sửa vùng chạm, ngắt dòng, khóa thao tác khi offline|Axe và thao tác ở mép cuộn qua trên hai engine. Còn kiểm bằng thiết bị trợ năng thật.|
|Notes và Reminders|Dùng thay đổi chung, giữ trình sửa riêng|Đã kiểm lưu, hủy, xóa, lịch lặp và Undo của Reminders. Notes không có Undo.|
|Expenses|Đã sửa thu, chi, nhóm danh mục và khung kỳ|Đã kiểm USD/VND, kỳ, hạn mức, danh mục, dư nợ, trả nợ, quỹ liên kết và khôi phục. J4e đã qua trên Chromium và WebKit. Thử lại chỉ tồn tại khi còn thông báo.|
|Habits, Journal|Giữ lịch và đồ thị, hưởng sửa khung và tháng|Đã kiểm sửa, hủy, xóa, tạm dừng và tiếp tục Habits, Undo Journal. Chưa thử mọi mốc ngày.|
|Profile, Activity, billing|Giữ nghiệp vụ, dùng khung và dialog mới|Đổi ngôn ngữ, nền, đăng xuất, liên kết, trạng thái gói. Không thanh toán, chưa xác nhận push thật.|
|PWA, cache|Giữ worker, thay điều kiện nút trên web|Đã kiểm bản lưu, chưa lưu, cập nhật và kết nối lại. Chặn bởi môi trường Windows đối với iOS thực.|

## Hạng mục chung cần chủ sản phẩm quyết định

- J2a giữ nháp trong bộ nhớ theo hội thoại đang xem là phạm vi nhỏ nhất ngăn mất nội dung khi quay lại. Nếu cần phục hồi sau khi đóng PWA, cần quy định thời hạn, xóa khi đổi tài khoản và dữ liệu nhạy cảm. Không triển khai lưu bền. Android kiểm tra ChatScreen.kt và ChatViewModel.kt khi mở PluginDestinations rồi quay về, thêm test đổi hội thoại, đăng xuất và thoát muộn. J2b cân nhắc thêm Open theo appId trong ChatAppsSheet.kt và chỉ báo gửi ngay cùng điều kiện online.
- J4e đã xử lý ở web. Khi mở phạm vi Android, bổ sung hành động thử lại tại ExpensesScreen.kt, trong ExpensesViewModel.kt kiểm ID theo kỳ trước khi gửi lại đúng dữ liệu DELETE. Thêm test lỗi 500 trước ghi, mất phản hồi sau ghi, bấm đúp và 404 vào ExpensesViewModelTest.kt. Giữ nguyên API và khóa chuỗi chung.
- J4b hiện dùng superin_error_invalid_input. Đề xuất thêm expenses_amount_invalid trong apps/expenses/ui/src/main/res/values và values-vi/strings.xml, nêu số dương, tối đa 10 chữ số nguyên và 2 chữ số thập phân. Dùng ở ExpenseEditorSheet và IncomeSheet Android rồi chạy uv run python tools/codegen/generate.py và đổi khóa trên web. Không tự thêm chuỗi web hoặc thay chuẩn tiền. Kiểm tra cùng trạng thái chỉ đọc ở Todo, Shopping Android.
- J6 nếu muốn phân biệt “không có bản lưu” với “bản lưu lúc …”, cần đưa savedAt ra giao diện đọc snapshot, thêm tài nguyên EN/VI dùng chung và kiểm thử cache hết hạn. Gói web vẫn chỉ xem trạng thái. Cần xem lại câu báo mua không khả dụng khi backend trả premium_required cho lượt cài.
- Trước phát hành thử trên Safari và bản cài iPhone, ưu tiên bàn phím, vùng an toàn, VoiceOver, kéo đóng và cập nhật khi mở lại. Không thay Android, backend, file sinh, dependency hoặc hệ thống phát hành trong đợt này.
