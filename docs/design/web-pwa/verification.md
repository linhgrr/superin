
# Xác minh · 14–15/12/2026

## Cách lặp lại

Windows, Node 22.23.1, npm theo lockfile, Next 16.4.6, Playwright 1.65.1 ngoài dự án, Chromium headless 159.0.8154.6, WebKit 27.2 cho Windows. Không dùng dữ liệu thật. Chạy export với API loopback, không gọi production. Để tái hiện J2a và J4b trong checkout cần kiểm, đặt Playwright bên ngoài dự án trên NODE_PATH, rồi từ gốc trong PowerShell thực hiện

~~~powershell
$env:NEXT_PUBLIC_API_BASE_URL = "http://localhost:4189"
$env:NEXT_PUBLIC_GOOGLE_CLIENT_ID = "fixture"
Set-Location web
npm run build
python -m http.server 4189 --bind 127.0.0.1 --directory out
~~~

Từ cửa sổ khác ở gốc chạy `node docs/design/web-pwa/replay.cjs` và thêm `--webkit` cho engine thứ hai. Dừng máy chủ sau đó. [Kịch bản](replay.cjs) và [dữ liệu](fixtures.json) chỉ dùng cho QA, không vào bundle. Có thể chạy kịch bản với `--baseline` trước bản sửa, bỏ kiểm tra bổ sung về nháp, aria-invalid, thử lại khôi phục và hai danh sách. Ảnh xuất ra thư mục tạm mới. Kịch bản tái hiện trục chính, J4e và quét hai danh sách ở bảy kích thước. Các phép thử có máy chủ bên dưới thực hiện riêng. Lần đo ban đầu dùng máy chủ tĩnh Node tại cùng địa chỉ. Lần kiểm tra bổ sung phục vụ bản export bằng StaticFiles trên loopback. Kịch bản dùng viewport CSS, locale en-US, light, Asia/Tokyo, 13h ngày 14/12, không bóp băng thông, dữ liệu giả, bắt đầu ở đầu trang. Cố định giờ bằng Playwright cho ảnh, dùng đồng hồ thật cho lượt reload và đổi tài khoản vì clock giả có thể làm timeline chuyển cảnh bị âm sau reload.

## Ảnh thực tế

Ảnh thu nhỏ bên trái trước, bên phải sau. Bộ đôi 390×844 và 1440×900, ngoại trừ quota 667×375. Hình ảnh là bằng chứng hiển thị, tương tác dựa vào DOM và nhật ký yêu cầu.

|Ca|Điện thoại|Desktop|Kết quả|
|---|---|---|---|
|J2 bắt đầu|[Chat](evidence/empty.webp)|[Chat](evidence/wideempty.webp)|Gợi ý gửi ngay có biểu tượng, gợi ý điền không có.|
|J2a|[Kết quả](evidence/sent.webp) · [Todo](evidence/todo.webp) · [Back](evidence/return.webp)|[Back](evidence/widereturn.webp)|Trước trả chuỗi rỗng và BODY. Sau trả Draft 2 và nút trong đúng thẻ. Forward mở lại Todo có params.|
|J2b–J3|[Bảng ứng dụng](evidence/picker.webp) · [My apps](evidence/apps.webp)|Thanh bên giữ lối tắt|Nút Open Todo từ dấu cộng mở danh sách 12 việc. My apps dùng biểu tượng theo appId và hiện đủ hàng cuối.|
|J2c|[Hết lượt](evidence/quota.webp)|—|Khối cuộn riêng, Upgrade cuộn tới được, ô nhập nằm trên thanh tab.|
|J4b|[Kỳ](evidence/expenses.webp) · [Số 0](evidence/zero.webp)|[Kỳ](evidence/wideexpenses.webp) · [Số 0](evidence/widezero.webp)|Save khóa ở 0, có lỗi gắn với trường, sửa 45000 → PATCH → hàng đổi số. [Lỗi 500](evidence/expense-failure.webp) giữ dữ liệu nhập, thử lưu lại thành công. [Thu nhập](evidence/income-error.webp) cũng báo lỗi.|

## Các phép thử bổ sung

- J1 mô phỏng redirect hủy, sai state và thành công. Hủy về đăng nhập, lỗi có thông báo. Phiên mới chọn Todo và Reminders, Start phát hai yêu cầu cài và mở Chat. Không đăng nhập Google thật. Chưa đo riêng mạng khởi động chậm.
- J2 luồng POST giả tại localhost phát 14 phần cách 120 ms. Bấm đúp chỉ có một POST. Sau cuộn lên, scrollTop giữ 130 khi chiều cao nội dung từ 2710 lên 3694, qua My apps rồi về vẫn 130. Ngắt trước done → tự nối lại → Try again dùng cùng client_message_id và nhận thẻ. Sự kiện text + ask + done cho phép chọn Tomorrow, gửi đúng giá trị 2. Đã mở lịch sử, bấm sao chép và mở báo cáo, chưa xác thực clipboard hệ điều hành hoặc gửi báo cáo. Chưa chạy hết nhánh phân trang, xóa lịch sử và hỏi nhiều lựa chọn.
- J3 chi tiết Notes, POST cài lỗi 500 → lỗi tại sheet → cài lại → Open. Hủy Remove không gửi DELETE. Trả premium_required đưa sang billing, không mua. Đã kiểm tuyến Activity và Billing bằng fixture, không kiểm dịch vụ trả tiền.
- J4 Todo đổi 2/12 → 3/12 và PATCH đúng id, tên liền 118 ký tự xuống dòng. Shopping bấm Milk hai lần theo thứ tự → true rồi false. Habits ghi và bỏ ngày hiện tại → 1/1 rồi 0/1. Đã mở [Notes dài](evidence/notes-edit.webp), [Reminders](evidence/reminder-detail.webp) và [Journal](evidence/journal-detail.webp). Escape ở Notes trả focus đúng hàng. Đã xem Assets, Funds trống, chi tiêu VND, thu và số vượt chi. Xem kết quả ghi, xóa và khôi phục ở mục J4 bên dưới.
- J5 đổi Dark và Tiếng Việt ở [Profile](evidence/vi-profile.webp). Sign out dọn bảng snapshots về 0. Phiên thử thứ hai không nhận nháp phiên A. Kiểm cold Back từ Notes về Chat, tab My apps → Todo → Back, mô phỏng thông điệp superin.open tới Todo. Chưa xác nhận push đến máy khóa, resume qua đêm, đổi tài khoản nhiều cửa sổ hoặc quyền thông báo hệ điều hành.
- J6 dùng context dùng một lần với service worker thật. Mở Todo online, reload offline và chặn API → [12 việc đã lưu](evidence/offline-real.webp), checkbox Todo ở bản cuối bị khóa. Notes chưa cache báo lỗi có Try again. Send khóa khi mất mạng và mở lại sau khi kết nối. SW cũ activated, worker mới installed và chờ, đóng trang rồi mở lại chỉ còn activated. Manifest, icon 192, 512 và apple-touch-icon đều HTTP 200. Không thử vòng đời cài gỡ PWA thật. Banner dùng chung nói về dữ liệu đã lưu ngay cả khi màn hình chưa có bản lưu, chưa hiển thị mốc cập nhật.

## J4 · Kiểm tra thao tác và dữ liệu lưu

Dùng bản export trỏ tới localhost, FastAPI của checkout và MongoDB 7 chạy bằng tmpfs riêng. Tạo phiên có quyền thử theo fixture của plugin, cài bảy ứng dụng trên tài khoản giả, chặn mạng ngoài và service worker cho loạt này. Không chạy thanh toán, OAuth, push hay mô hình thật. Dữ liệu ở ngày 14/12/2026 theo Asia/Tokyo, en-US sáng. Chạy tương tác bằng Playwright, đối chiếu GET độc lập với dữ liệu trên màn hình. Dùng các đường dẫn dưới /v1/apps/expenses gồm expenses, assets và goals để kiểm số dư, liên kết và các lần trả. Dùng đồng hồ thật để kiểm reload. Kịch bản trong bảng cần máy chủ thử có ghi dữ liệu, không chạy trên máy chủ tĩnh của replay.cjs.

### Tài chính

Chạy chuỗi chính trên Chromium 390×844 và WebKit 1440×900 với hai người dùng mới. Số trong bảng dùng USD trừ khi ghi VND. Các bước trên cùng một hàng đi từ trái sang phải.

|Thao tác|Đối chiếu sau lưu, xóa và Undo|
|---|---|
|Danh mục|Mặc định không có nút thêm. Sửa Food thành Dining, xóa chuyển 18,75 chi và 300 hạn mức vào Other, Undo trả đúng danh mục. Trong phiên thử riêng bật CUSTOM_CATEGORIES như test plugin. Thêm Garden, đổi tên Plants, ghi chi Fern, đặt hạn mức 150. Hủy xóa giữ bản ghi. Xóa chuyển cả khoản 15 và hạn mức sang Other. Undo khôi phục đúng khóa và phân bổ.|
|Ngân sách và kỳ|Sửa hạn mức 150 → 120, tắt ngân sách, Undo còn 105 sau khoản 15. Đổi ngày đầu kỳ 1 → 25 → Undo về 1. Kỳ bắt đầu 25/11 kết thúc 24/12. Kiểm riêng Last day → 30/11 rồi Undo về 25/11.|
|Chi và thu|Đổi Fern 15 thành Fern pot 19,50. Đổi Salary 800 thành Wages 900. Xóa rồi Undo từng bản ghi. Kiểm tên, số tiền và phần còn lại 880,50.|
|Tài khoản|Tạo tài khoản ngân hàng 1.500, đổi tên Reserve và số dư 1.600. Hủy xóa, xóa, Undo. GET trả lại số dư và tên đã sửa. Kiểm riêng thêm khoản nợ thẻ 150 rồi xóa, tài sản ròng 1.480 → 1.330 → 1.480.|
|Cho vay và đi vay|Cho Ada vay 300, sửa ghi chú và ghi nhận trả 80. Xóa rồi Undo giữ lần trả và dư 220. Tất toán rồi Undo khôi phục dư 220. Tất toán lại, vay Bo 120, trả hết rồi Undo. [Tài sản ròng](evidence/assets-usd.webp) về 1.480. Thử riêng sửa các lần trả và hạn, bỏ một lần trả, nhập 400 trên khoản 300 thì Save bị khóa.|
|Quỹ thủ công|Nạp 250, rút 30, chi 40 từ quỹ. Đổi tên và mục tiêu. [Sau xóa](evidence/fund-deleted.webp) → [sau Undo](evidence/fund-restored.webp) khôi phục cả hai lần biến động và khoản chi, còn 180 trên mục tiêu 600. Sau reload, thu 900 trừ chi ngoài quỹ 19,50 và tiền ròng vào quỹ 220 còn **660,50**. Khoản 40 không bị trừ lần hai.|
|Quỹ gắn tài khoản|[Safety](evidence/funds.webp) liên kết Reserve, số dư 1.600 vượt mục tiêu 1.500. Xóa tài khoản đưa tiến độ về 0. Undo khôi phục liên kết và 1.600. Thử riêng mẫu Tết, hạn 06/02/2027, góp 750.000 trên 3.000.000 VND được 25%. Bỏ lần góp và hạn thì tiến độ về 0, không còn gợi ý theo tháng.|
|Nhiều tiền tệ|Tạo sẵn một khoản chi và tài khoản VND qua API thử để tiền tệ xuất hiện trong bộ chọn. [Ngân sách 100.000 VND](evidence/budget-vnd.webp) còn 60.000, sửa chi từ 40.000 thành 45.000 còn 55.000. Hạn mức USD vẫn 120. Đổi Assets giữa 750.000 VND và 1.480 USD. Thử riêng tắt ngân sách VND, sang tháng trước rồi Undo, quay lại thấy khôi phục đúng kỳ.|

Các phép thử riêng ở trên dùng Chromium 390×844. Ảnh thuộc nhiều lượt độc lập, gồm cả lượt chưa bật danh mục tùy chỉnh. Cờ này chỉ thay đổi trong tiến trình thử. Không sửa cấu hình sản phẩm.

### J4e · Đã sửa lỗi P1 khi hoàn tác khoản chi trên web · 15/12/2026

Trước sửa, HTTP 500 khi khôi phục chỉ hiện thông báo, không thể thử tiếp. Sau sửa, [thông báo có nút Thử lại](evidence/undo-500-vi.webp). Bấm nút sẽ kiểm tra ID trong kỳ chứa ngày chi. Nếu khoản chi đã có, ứng dụng chỉ đọc lại dữ liệu. Nếu chưa có, ứng dụng gửi lại đúng ID và nội dung từ DELETE tới /restore. Không gọi API tạo mới. [Sau thử lại](evidence/undo-retry-vi.webp) còn một dòng Coffee, tổng 45.000 ₫.

Kiểm với FastAPI và MongoDB tạm, Playwright Chromium 390×844 và WebKit 1440×900, en-US, ngày 15/12 tại Tokyo. Chọn ngày bắt đầu 25 để kỳ của khoản chi tháng 12 mang khóa tháng 11. Dùng tài khoản riêng trên mỗi trình duyệt. Playwright chặn yêu cầu trước khi gửi hoặc thay phản hồi sau khi nhận HTTP 200 thật. Đối chiếu số POST, ID, tổng và số hàng qua GET độc lập và mở lại UI sau reload.

|Trường hợp|Kết quả|
|---|---|
|500 trước khi ghi|GET sau lỗi có 0 hàng. Nhấn Thử lại gửi đúng một POST bổ sung cùng nội dung. GET sau đó có 1 hàng đúng ID và tổng 45.000 ₫.|
|Máy chủ đã ghi, thay phản hồi bằng 500 hoặc ngắt kết nối|Cả hai trường hợp đều chỉ có một POST tính cả lần Undo. Thử lại đọc được ID, không nhân đôi khoản chi.|
|Hai lần lỗi, đổi tháng và bấm đúp|Hai POST bị chặn, lần bấm đúp chỉ phát thêm một POST. Vẫn ở kỳ trước, trở lại kỳ gốc thấy đúng một khoản.|
|Offline, rời trang, 404 · Chromium|Thử khi offline không ghi, kết nối lại bấm được. Back về Chat không còn nút cũ. Giả lập 404 expenses_not_found khi ID vẫn vắng thì hiển thị lỗi, không báo thành công.|
|Tiếng Việt · Chromium|Xoá → Hoàn tác → lỗi 500 → Thử lại. GET và reload khớp số tiền, ID và số hàng.|

**Lặp lại.** Chạy lệnh replay ở đầu báo cáo trên từng engine. Hàm checkExpenseUndo giả lập 500 trước và sau khi ghi ở cả hai kích thước. Log phải hiện attempts bằng 2 rồi 1. Kiểm thử controller trong web bằng `npm test -- src/apps/expenses/ExpensesController.test.ts` bao gồm đọc kỳ thất bại, thoát khi GET còn chạy, chỉ nhận 404 là đã khôi phục nếu GET xác nhận ID và không ghi đè bản sửa từ phiên khác.

**Giới hạn.** Dùng thông báo có hành động hiện hành, tối đa 10 giây mỗi lần, có thể bị thông báo mới thay thế. Không xếp hàng ngầm hay lưu qua reload. Máy chủ nhận một lần khôi phục cho mỗi dấu xóa. Danh sách kỳ có giới hạn 500 hàng nên không suy ra thành công chỉ từ lỗi 404. Chưa mô phỏng hai thiết bị cùng khôi phục rồi xóa lại cùng ID, hoặc chờ hết hạn thật. Không thay đổi hành vi của Android, các loại bản ghi khác hay API.

### Sáu ứng dụng còn lại

Trên cả hai cấu hình, tạo → sửa → mở lại → hủy thay đổi hoặc hủy xác nhận → so GET với trước khi hủy → xóa. Cả 12 danh sách đều trống sau xóa. Với ba ứng dụng có Undo cho từng hàng, bấm Undo rồi so toàn bộ trường trả về, gồm cả ID. Sau reload cả 12 màn hình đều khớp trạng thái dự kiến.

|Ứng dụng|Đã kiểm|Sau xóa|
|---|---|---|
|Notes|Sửa tiêu đề, nội dung và hai thẻ. Hủy sửa tiếp không ghi đè.|DELETE 204, không có Undo.|
|Journal|Sửa nội dung và tâm trạng, xu hướng chuyển sang Great. Bỏ nháp ở hộp xác nhận.|Undo khôi phục đúng ngày, nội dung và tâm trạng.|
|Reminders|Đổi nội dung và lịch hằng ngày sang hằng tuần. Kiểm múi giờ và lần kế tiếp trên UI và API.|Undo trả lại lịch, không thử phát thông báo thật.|
|Habits|Đổi tên, hủy xóa rồi xác nhận xóa. Chromium còn kiểm ghi ngày, tạm dừng, tiếp tục và xóa cả lịch sử.|DELETE 204 sau xác nhận, không có Undo xóa thói quen.|
|Shopping|Sửa tên, số lượng và quầy. Xóa bằng bàn phím. Trên Chromium thử thêm kéo ngắn 46 px và kéo 160 px bằng chuột.|Undo giữ đủ trường. Khi dọn mục đã mua, Cancel giữ cả hai, Clear all chỉ xóa Yogurt, giữ Rice. Không có Undo cho dọn hàng loạt.|
|Todo|Đặt, bỏ, đặt lại hạn và đánh dấu hoàn tất. Hủy sửa hạn. Danh sách không có trình đổi tên.|DELETE 204, không có Undo.|

## Khả năng truy cập, thiết bị và chuyển động

Kiểm thử EN sáng cả hai kích thước trên Chromium và WebKit. Bổ sung [VI tối](evidence/vi-sent.webp) WebKit điện thoại với reduce motion, VI sáng Chromium desktop, EN tối điện thoại Chromium và desktop WebKit. Chat VI tối đo lại ở 320×568, 375×667, 390×844, 430×932, 768×1024, 799/800×730, 959/960×710, 844×390 và 1440×900. Không thấy tràn ngang vùng Chat trong phép đo. Rail 248 từ 960. Bốn nút dưới 87×54 ở 390. Mô phỏng visualViewport còn 424 px, đáy textarea ở 407, composition và xuống dòng cho “Tiếng Việt” rồi “dòng hai”, xoay ngang vẫn còn cả hai dòng. Không phải gõ Telex thật. Phóng cỡ chữ hiển thị 2 lần bằng CSS cho mẫu 320, số tiền và nhãn xuống dòng. Tên tab VI có thể ngắt giữa từ, ký hiệu tiền có thể tách dòng, emoji danh mục có thể vượt hộp. Chưa xác nhận toàn bộ ở zoom trình duyệt hoặc Dynamic Type.

axe-core 4.14.0 với các thẻ wcag2a, wcag2aa, wcag21aa, wcag22aa. Quét lại 13 tuyến ở 390×844 trên Chromium gồm Chat, Store, My apps, Profile, Activity, Billing và bảy ứng dụng. **0 vi phạm được báo trong mẫu.** Hai tiêu đề kỳ đã có cấp tiêu đề. Mẫu Todo và Shopping dùng 12 hàng mỗi danh sách. Đã kiểm thêm sáu ứng dụng ngoài Expenses có hàng đã sửa ở 390×844 Chromium và 1440×900 WebKit, không thấy vi phạm trong các lần quét này.

|Kiểm tra biên vùng cuộn ở 390×844|Trước sửa thanh dưới|Sau sửa|
|---|---|---|
|Todo · Set deadline thứ năm|axe tính còn 8 px chiều cao có thể bấm|Focus vào nút 101×44, y=356–400. Bấm mở hộp đặt hạn và Cancel đóng được.|
|Shopping · Clear bought items|axe tính còn 4 px chiều cao có thể bấm|Focus vào nút 61×48, y=480–528. Bấm mở xác nhận và Cancel đóng được.|

Hai nút vốn nằm dưới đường cắt, hình chữ nhật của chúng giao với thanh nhập cố định. PluginScaffold dành vùng riêng từ thanh tác vụ đến đáy và đo khoảng đệm trên cùng các nút. Khoảng cách mặc định giữa mép cuộn và thanh tăng từ 8 lên 24 px, đổi lại danh sách thấp hơn 16 px, đáy vùng cuộn từ y=708 lên 692. Không bỏ quy tắc axe hay loại nút khỏi thứ tự focus.

[replay.cjs](replay.cjs) kiểm cả hai danh sách trên Chromium và WebKit tại 320×568, 375×667, 390×844, 430×932, 768×1024, 844×390 và 1440×900. **28/28 lượt quét không báo vi phạm.** Tại mỗi kích thước, kịch bản kiểm khoảng cách tối thiểu 24 px và xác nhận có thể bấm ô nhập và My apps. Mỗi engine còn kiểm focus, kích thước, mở và đóng hai hộp ở 390.

Kiểm riêng Chromium ở các vị trí cuộn 15, 60, 129, 256 px và cuối danh sách. Khi mô phỏng bàn phím còn 424 px, ô Todo kết thúc ở 415, Enter tạo được hàng. Trong Shopping, mất mạng đẩy ô nhập lên 40 px, khóa Add và Clear. Kết nối lại dọn được các mục đã mua. Kiểm điểm giữa các nút tab và ô nhập ở bốn kích thước. Kiểm thêm khi tăng cỡ chữ CSS 200% ở 320. Trên WebKit 375×667, thêm “Tỏi và ớt” rồi đổi quầy và số lượng, GET giữ đúng dấu.

Kết quả tự động không chứng nhận đạt AA. Không thấy cảnh báo tương phản chữ trong mẫu quét, chưa đo hết non-text và mọi trạng thái. Ở sheet ứng dụng, sau sửa 56/56 bước Tab và Shift+Tab ở từng engine giữ focus bên trong. Escape về Show your apps. Chọn gợi ý điền trả về textarea. Ở editor có thay đổi, Escape hỏi hủy, Escape lần nữa giữ nguyên.

Đã phát lại video Chromium điện thoại trước/sau ở tốc độ 1×, xem chuỗi khung đầu và khung mẫu toàn luồng. Có khoảng mờ khi đổi trang, không tính tốc độ khung hình từ video. Bản ghi tạm không lưu trong repo. Không kiểm được VoiceOver, TalkBack, Safari tab, iOS Simulator, iPhone standalone, Android thật, cử chỉ cạnh, ngắt kéo giữa chừng, bàn phím hoặc safe-area phần cứng.

## Kết quả đo cục bộ

Chromium trên cùng máy Windows, cùng fixture, localhost, không giới hạn CPU. Ba cặp mở lạnh Todo ở 390, thứ tự trước rồi sau từng lượt, service worker được phép đăng ký trong profile mới. FCP trước 324/308/308 ms, sau 316/312/328 ms. Trung vị từ 308 thành 316 ms. Cỡ mẫu nhỏ và khoảng đo giao nhau, chưa có cơ sở nói nhanh hơn.

Một cặp bản ghi theo kích thước cho Chat → Todo → Back → Forward → Coffee, đo trước lần chỉnh focus đầu sheet cuối cùng. Tổng các layout shift không kèm nhập gần đó từ PerformanceObserver, không áp dụng cửa sổ tính CLS chính thức. 390 từ 0,094 xuống 0,069, 1440 từ 0,018 xuống 0,012. Ở phép đo riêng khi tải Chat, cụm chào từng dịch 134 px khi catalogue về. Chừa chỗ trước cho gợi ý loại được dịch chuyển này trong mẫu. Long task ≥50 ms ở 390 từ 0 lên 2 (75 và 66 ms), desktop từ 3 xuống 0. Event Timing lớn nhất quan sát trong log điện thoại từ 48 lên 80 ms. Cần đo lặp trên thiết bị thật trước khi quy nguyên nhân, chưa có INP, FPS hay kết quả thực địa. Precache 44 tệp từ 3736 lên 3740 KiB ở đợt đầu. Bản build thử J4e đạt 3741 KiB.

## Gate

|Lệnh|Gốc|Cuối|
|---|---|---|
|npm run typecheck|Đạt|Đạt|
|npm run lint|Đạt|Đạt|
|npm test|1018/1018|1026/1026, 77 tệp. Trước J4e đạt 1020/1020.|
|npm run build|Đạt|Đạt|
|uv run python tools/lint/check_parity.py|Đạt|Đạt|
|uv run python tools/lint/check_isolation.py|Đạt|Đạt|
|uv run python tools/lint/check_composable_strings.py|Đạt|Đạt|
|git diff --check|Đạt|Đạt, có thông báo chuẩn hóa LF/CRLF|

Đợt J4 chạy thêm `uv run pytest -q apps/expenses/tests apps/notes/tests apps/reminders/tests apps/habits/tests apps/journal/tests apps/shopping/tests apps/todo/tests` từ gốc. Đặt SUPERIN_MONGODB_URI trỏ đến MongoDB tạm và kiểm địa chỉ trước khi chạy. **1.000/1.000 đạt** trong 723 giây. Có 2.499 cảnh báo lặp lại trong pytest thuộc InsecureKeyLengthWarning của JWT thử và PydanticDeprecatedSince211 trong Beanie. Đây là kết quả của bảy plugin, không bao gồm toàn bộ server/tests. Đã build lại với cấu hình cục bộ thông thường sau lượt loopback.

Ngày 15/12, J4e thêm sáu ca kiểm thử web. Chạy lại toàn bộ 77 tệp, gồm cả hai ca của đợt trước về nháp và quy tắc tiền. Chạy lại riêng `uv run pytest -q apps/expenses/tests/test_expenses_api.py apps/expenses/tests/test_expenses_fund_spend.py server/tests/test_scoped_repo.py` với MongoDB dùng một lần. **66/66 đạt**, 143 cảnh báo thuộc hai nhóm JWT thử và Beanie ở trên. Kết quả này có các ca trùng bộ ngày 14/12, không cộng dồn.

Chạy tuần tự replay.cjs bản cuối với Chromium và --webkit. Cả hai đều đạt ở 390×844 và 1440×900, đủ tám lượt thử J4e. Lượt khởi động đồng thời ban đầu lỗi mở trang và hết thời gian chờ, chưa tới bước Undo. Định dạng ảnh WebP thu nhỏ để đối chiếu, không dùng đo tương phản. Các lỗi HTTP thử có chủ đích và lỗi fixture sai lớp bọc items trong lúc dựng Reminders/Shopping đã được tách khỏi lỗi sản phẩm và chạy lại với schema đúng.
