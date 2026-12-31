  
**CSC13009 – Mobile Application Development**

**Project Proposal**

1. **Information**

**Group ID:** 6

**Group name:** 3changlinhngulam

**Project name:** RoomMate – Ứng dụng Android quản lý chi phí và sinh hoạt cho nhóm sinh viên/người đi làm ở chung

**Members:**

| ID | Student ID | Full name |
| :---- | :---- | :---- |
| 1 | 24120103 | Hoàng Trọng Nghĩa |
| 2 | 24120110 | Nguyễn Hoàng Nhật |
| 3 | 24120069 | Trần Hoài Bảo Khang |

2. **Project Introduction**

- **Bối cảnh:** Sinh viên và người đi làm thuê trọ thường ở ghép 3–6 người nhưng ít giao tiếp, ngại chia tiền. Tiền phòng, điện nước, internet, việc nhà và đồ dùng chung hiện được quản lý bằng nhóm chat hoặc sổ tay, Excel nên dễ nhầm lẫn, thất lạc hóa đơn và phát sinh mâu thuẫn khi đối chiếu ai đã trả, ai còn nợ.

- **Giải pháp:** RoomMate gom chi phí, khoản nợ, công việc, đồ dùng và cả cuộc trò chuyện của phòng vào một ứng dụng. Thành viên chỉ cần gửi ảnh hóa đơn vào chat nhóm, hệ thống tự đọc và tạo khoản chi chung; mọi yêu cầu đều có quy trình người gửi – người duyệt rõ ràng và lịch sử lưu lại đầy đủ.

- **Ví dụ:** Phòng 4 người dùng một nhóm chat Messenger/Zalo, mỗi người gửi hóa đơn chi tiêu chung lên rồi dùng Excel để chia tiền, phân việc nhà, quản lý đồ dùng. Thông tin bị trôi trong cuộc trò chuyện, khó kiểm soát, dễ thiếu sót và dẫn đến xích mích. Với RoomMate, ảnh hóa đơn gửi trong chat được chuyển thẳng thành khoản chi và công nợ của từng người.

- **Đối tượng sử dụng:** nhóm sinh viên ở ký túc xá hoặc phòng trọ, nhóm người đi làm thuê chung căn hộ.

- **Điểm khác biệt:** các ứng dụng tương tự (Flatastic, Splitwise…) chưa bám sát bối cảnh thuê trọ ở Việt Nam. RoomMate tập trung vào chat nhóm gắn liền với chi tiêu (gửi hóa đơn là có khoản chi), tính điện nước theo chỉ số công tơ, chia tiền theo số ngày ở và quy trình xác nhận thanh toán giữa các thành viên.

3. **Project description**

- **Nền tảng và backend:** ứng dụng Android native. Backend do nhóm tự xây dựng, không sử dụng nền tảng BaaS (như Firebase/Supabase); dự kiến dùng Spring Boot cung cấp REST API, xác thực bằng JWT (access/refresh token) và xác minh Google token ở phía server, phân quyền theo vai trò và theo phòng.

- **Dữ liệu và realtime:** PostgreSQL lưu dữ liệu quan hệ giữa phòng, thành viên, khoản chi, công nợ; dùng transaction để số dư không bị lệch khi nhiều người thao tác cùng lúc. WebSocket cho chat nhóm; scheduled job sinh kỳ thu định kỳ, xoay lịch trực, nhắc hạn. Thông báo đẩy gửi qua Firebase Cloud Messaging, chỉ làm kênh truyền tới điện thoại, không lưu dữ liệu ứng dụng.

- **Lưu trữ ảnh, OCR và triển khai:** ảnh hóa đơn và minh chứng lưu trên server của nhóm (hoặc MinIO); ứng dụng chỉ chụp và tải ảnh hóa đơn lên, server gửi ảnh cho Gemini API (Google AI Studio) để đọc hóa đơn; đóng gói bằng Docker, tài liệu API bằng Swagger/OpenAPI.

- **Vai trò người dùng:**

  * **Chủ phòng:** tạo phòng, duyệt thành viên, phân quyền, quản lý kho đồ tiêu hao, duyệt các yêu cầu quan trọng (vắng mặt, rời phòng); khi rời phòng phải nhượng quyền chủ phòng cho thành viên khác.

  * **Thành viên:** tham gia phòng, chat, gửi hóa đơn, ghi chi phí, thanh toán, nhận việc nhà, ghi nhận sử dụng đồ dùng, đề xuất và bỏ phiếu.

  * **Quản trị viên hệ thống:** quản lý tài khoản, xử lý nội dung bị báo cáo, theo dõi thống kê toàn hệ thống.

- **Các nhóm chức năng:**

  * **Tài khoản, phòng và thành viên:** xác thực, phòng, mời và phân quyền thành viên, lịch ở, rời phòng và nhượng quyền chủ phòng.

  * **Giao tiếp và cộng tác:** chat nhóm, thông báo, biểu quyết, sự kiện, báo cáo sự cố.

  * **Tài chính chung:** khoản chi và cách chia, nhận diện hóa đơn tự động, khoản thu định kỳ, điện nước, công nợ, thanh toán, quỹ chung, tiền cọc phòng, báo cáo.

  * **Việc nhà và lịch trực:** phân công, luân phiên tự động, xác nhận hoàn thành.

  * **Mua sắm và đồ dùng:** mua sắm chung, kho đồ tiêu hao và tài sản chung.

  * **Quản trị hệ thống:** tài khoản, nội dung vi phạm, thống kê toàn hệ thống.

- **Phần có chiều sâu thuật toán và nghiệp vụ:**

  * **Chia chi phí và đối soát công nợ:** nhiều quy tắc chia (đều, tỷ lệ, số tiền cố định, số ngày ở) và thuật toán rút gọn số lần chuyển tiền giữa các thành viên; cập nhật số dư trong transaction.

  * **Nhận diện hóa đơn:** server gửi ảnh hóa đơn cho Gemini và nhận lại tổng tiền, ngày, cửa hàng, danh mục gợi ý dưới dạng JSON theo schema cố định, rồi kiểm tra lại kết quả; phát hiện hóa đơn gửi trùng và tạo khoản chi nháp gắn với tin nhắn chat.

  * **Lịch trực luân phiên:** chủ phòng phân chia việc nhà cho các thành viên; hệ thống tự xoay vòng, bỏ qua người vắng mặt, gửi nhắc nhở đến từng người và báo cho chủ phòng khi việc đã xong hoặc trễ hạn.

  * **Quy trình gửi – duyệt:** các yêu cầu tham gia phòng, vắng mặt, thanh toán, hoàn thành việc, rời phòng đều có trạng thái, thông báo và lịch sử.

  * **Nhượng quyền chủ phòng:** phòng luôn có đúng một chủ phòng; khi chủ phòng rời đi, quyền được chuyển cho người được chỉ định hoặc tự động cho thành viên phù hợp nhất.

- **Luồng demo dự kiến:** tạo phòng → mời thành viên bằng QR và duyệt → khai báo lịch ở, một người đăng ký vắng mặt → thiết lập tiền phòng, nhập chỉ số điện nước → ghi khoản chi chia theo số ngày ở → gửi ảnh hóa đơn đi chợ vào chat nhóm, hệ thống đọc số tiền và tạo khoản chi nháp, người gửi xác nhận → xem đối soát công nợ, gửi minh chứng và xác nhận thanh toán → tạo lịch trực luân phiên, nộp ảnh hoàn thành → chủ phòng cập nhật kho đồ tiêu hao, món sắp hết tự vào danh sách mua sắm → xem báo cáo tài chính cuối tháng → chủ phòng rời phòng, nhượng quyền và tất toán.

- **Chức năng hỗ trợ (không tính vào danh sách feature):** hồ sơ cá nhân và cài đặt, dark mode, tìm kiếm và lọc, thông báo đẩy.

4. **Features**

   **Nhóm 1 – Tài khoản, phòng và thành viên (Feature 1–6)**

1) **Feature 1: Xác thực tài khoản.** Đăng ký, đăng nhập bằng email/mật khẩu và Google, quên mật khẩu và đặt lại qua email.

   * **Thao tác:** Đăng ký có kiểm tra định dạng email và độ mạnh mật khẩu, xác minh email, đăng nhập Google, giữ phiên đăng nhập bằng refresh token, đăng xuất.

   * **Dữ liệu:** tạo và đọc tài khoản người dùng, lưu hồ sơ cơ bản khi đăng ký lần đầu, quản lý phiên đăng nhập.

2) **Feature 2: Quản lý nhóm ở chung.** Tạo và quản lý phòng; một người có thể tham gia nhiều phòng.

   * **Thao tác:** Tạo phòng (tên, địa chỉ, ảnh, số người tối đa), sửa thông tin, chuyển nhanh giữa các phòng đã tham gia, giải tán phòng.

   * **Dữ liệu:** thêm/sửa/xóa phòng, liên kết người dùng – phòng.

3) **Feature 3: Mời và duyệt thành viên.** Mời người khác vào phòng bằng mã hoặc QR, chủ phòng duyệt yêu cầu.

   * **Thao tác:** Sinh mã mời và QR có hạn dùng (QR chứa liên kết mời), quét QR bằng camera điện thoại để mở ứng dụng và gửi yêu cầu tham gia, chủ phòng duyệt hoặc từ chối, xem danh sách thành viên.

   * **Dữ liệu:** lưu mã mời, yêu cầu tham gia và trạng thái (chờ/duyệt/từ chối).

4) **Feature 4: Phân quyền thành viên.** Màn hình phân quyền chi tiết cho từng thành viên trong phòng.

   * **Thao tác:** Ma trận quyền (thêm chi phí, duyệt thanh toán, giao việc, quản lý kho đồ dùng), xóa thành viên khỏi phòng, chủ động chuyển quyền chủ phòng cho thành viên khác.

   * **Dữ liệu:** cập nhật vai trò và quyền của thành viên, lưu lịch sử thay đổi quyền.

5) **Feature 5: Lịch ở và vắng mặt.** Ghi nhận ai ở trong phòng vào những ngày nào; là nguồn dữ liệu cho chia tiền theo số ngày ở (Feature 12\) và lịch trực luân phiên (Feature 21).

   * **Thao tác:** Khai báo ngày chuyển vào, đăng ký vắng mặt (về quê, đi công tác) kèm lý do, chủ phòng xác nhận, xem lịch ở của cả phòng theo tháng.

   * **Dữ liệu:** lưu các khoảng thời gian ở/vắng của từng thành viên và trạng thái duyệt.

6) **Feature 6: Rời phòng, tất toán và nhượng quyền chủ phòng.** Xử lý trọn vẹn khi một thành viên, kể cả chủ phòng, chuyển đi.

   * **Thao tác:** Gửi yêu cầu rời phòng; hệ thống tổng hợp công nợ còn lại, chuyển giao đồ dùng đang giữ, gỡ khỏi lịch trực. Nếu người rời là chủ phòng: bắt buộc chọn người kế nhiệm trước khi rời; nếu chủ phòng rời hoặc bị khóa tài khoản mà chưa chọn, hệ thống tự nhượng quyền cho thành viên ở lâu nhất và thông báo cho cả phòng. Chủ phòng (hoặc chủ phòng mới) duyệt hoàn tất.

   * **Dữ liệu:** cập nhật trạng thái thành viên, vai trò chủ phòng, công nợ, đồ dùng, lịch trực; lưu biên bản tất toán và lịch sử nhượng quyền.

   **Nhóm 2 – Giao tiếp và cộng tác trong phòng (Feature 7–11)**

7) **Feature 7: Chat nhóm của phòng.** Trò chuyện realtime giữa các thành viên, thay cho nhóm Zalo/Messenger.

   * **Thao tác:** Gửi tin nhắn văn bản và ảnh, trả lời, thả cảm xúc, ghim tin quan trọng, xem ai đã đọc. Thanh công cụ có các nút nhanh: Tải hóa đơn (chụp hoặc chọn ảnh), Tạo khoản chi, Tạo biểu quyết; thẻ khoản chi và biểu quyết hiển thị ngay trong luồng chat, bấm vào để mở chi tiết.

   * **Dữ liệu:** lưu tin nhắn, ảnh đính kèm, trạng thái đã đọc; liên kết tin nhắn với khoản chi hoặc biểu quyết được tạo từ chat.

8) **Feature 8: Bảng thông báo chung.** Đăng thông báo cho cả phòng.

   * **Thao tác:** Đăng, sửa, xóa thông báo kèm ảnh, ghim thông báo quan trọng, xem danh sách thành viên đã đọc.

   * **Dữ liệu:** lưu bài thông báo và trạng thái đã đọc của từng người.

9) **Feature 9: Biểu quyết trong phòng.** Bỏ phiếu cho các quyết định chung như mua đồ, nội quy, phương án sinh hoạt.

   * **Thao tác:** Tạo cuộc bỏ phiếu (một hoặc nhiều lựa chọn, hạn chót), bỏ phiếu, đóng cuộc bỏ phiếu, xem kết quả tổng hợp bằng biểu đồ.

   * **Dữ liệu:** lưu cuộc bỏ phiếu, các lựa chọn và phiếu bầu.

10) **Feature 10: Lịch sự kiện chung.** Lên lịch các sự kiện của phòng như họp phòng, sửa chữa, có khách đến.

    * **Thao tác:** Tạo, sửa, xóa sự kiện; chọn người liên quan; xem dạng lịch tháng; nhắc lịch trước giờ diễn ra.

    * **Dữ liệu:** lưu sự kiện và danh sách người tham gia.

11) **Feature 11: Báo cáo sự cố.** Báo hỏng hóc trong phòng và theo dõi đến khi xử lý xong.

    * **Thao tác:** Gửi sự cố kèm ảnh và mô tả, giao người xử lý, cập nhật trạng thái (mới/đang xử lý/đã xong), ghi chi phí sửa chữa nếu có.

    * **Dữ liệu:** lưu sự cố, ảnh, người xử lý và lịch sử trạng thái.

    **Nhóm 3 – Quản lý tài chính chung (Feature 12–19, 26)**

12) **Feature 12: Ghi nhận và phân bổ khoản chi chung.** Ghi một khoản chi và chọn cách chia ngay trên cùng màn hình.

    * **Thao tác:** Nhập người trả, số tiền, danh mục, ảnh hóa đơn; chia đều, theo tỷ lệ, số tiền cố định hoặc theo số ngày ở (lấy từ Feature 5); kiểm tra tổng phân bổ khớp với số tiền; sửa và xóa khoản chi.

    * **Dữ liệu:** lưu khoản chi và tính toán phần phải trả của từng thành viên.

13) **Feature 13: Nhận diện hóa đơn tự động.** Biến ảnh hóa đơn gửi trong chat thành khoản chi chung của cả phòng.

    * **Thao tác:** Bấm Tải hóa đơn trong chat; hệ thống đọc ảnh bằng OCR, trích xuất tổng tiền, ngày, cửa hàng, gợi ý danh mục và tạo khoản chi nháp (người trả là người gửi, cách chia mặc định của phòng). Người gửi kiểm tra, sửa nếu đọc sai rồi xác nhận; khoản chi được thêm vào sổ chung và cả phòng nhận thông báo. Không đọc được thì chuyển sang nhập tay; cảnh báo khi hóa đơn có thể bị gửi trùng.

    * **Dữ liệu:** lưu ảnh hóa đơn, kết quả nhận diện (văn bản, các trường trích xuất, độ tin cậy), trạng thái nháp/đã xác nhận/đã hủy; tạo khoản chi và phần chia tương ứng (liên kết Feature 12).

14) **Feature 14: Quản lý khoản thu định kỳ.** Thiết lập các khoản cố định hằng tháng như tiền phòng, internet.

    * **Thao tác:** Tạo khoản thu định kỳ (số tiền, chu kỳ, ngày đến hạn, cách chia), hệ thống tự sinh kỳ thu mới, nhắc khi sắp đến hạn, tạm dừng hoặc kết thúc khoản thu.

    * **Dữ liệu:** lưu cấu hình khoản thu và các kỳ thu đã sinh.

15) **Feature 15: Tính điện, nước theo chỉ số.** Tính tiền điện nước từ chỉ số công tơ.

    * **Thao tác:** Nhập chỉ số đầu/cuối kỳ kèm ảnh đồng hồ, cấu hình đơn giá bậc thang, tự tính tiền và chia cho thành viên, xem lịch sử chỉ số từng kỳ.

    * **Dữ liệu:** lưu chỉ số, ảnh, bảng đơn giá và kết quả tính từng kỳ.

16) **Feature 16: Đối soát công nợ.** Tổng hợp ai nợ ai trong phòng.

    * **Thao tác:** Tính số dư của từng thành viên từ mọi khoản chi và thanh toán, đề xuất số lần chuyển tiền tối thiểu để tất toán, xem chi tiết từng khoản tạo nên số dư.

    * **Dữ liệu:** đọc khoản chi, phần chia, thanh toán; lưu kết quả đối soát theo kỳ.

17) **Feature 17: Xác nhận thanh toán.** Quy trình người trả gửi minh chứng, người nhận xác nhận.

    * **Thao tác:** Gửi thanh toán kèm ảnh chuyển khoản, người nhận xác nhận hoặc từ chối kèm lý do, cập nhật công nợ, xem lịch sử thanh toán.

    * **Dữ liệu:** lưu giao dịch thanh toán, minh chứng và trạng thái.

18) **Feature 18: Quản lý quỹ chung.** Quỹ góp chung của phòng.

    * **Thao tác:** Góp quỹ, chi từ quỹ có ghi lý do, theo dõi số dư, xem lịch sử giao dịch, đặt mức góp mỗi tháng.

    * **Dữ liệu:** lưu giao dịch quỹ và số dư.

19) **Feature 19: Báo cáo tài chính.** Thống kê chi tiêu của phòng.

    * **Thao tác:** Xem theo tháng, danh mục, thành viên bằng biểu đồ; so sánh giữa các kỳ; xuất báo cáo ra file PDF/CSV.

    * **Dữ liệu:** truy vấn tổng hợp từ khoản chi, khoản thu và thanh toán.

    **Feature 26: Quản lý tiền cọc phòng** (bổ sung sau, thuộc nhóm 3). Theo dõi ai đã góp bao nhiêu tiền cọc và nhắc nhận lại cọc khi rời phòng.

    * **Thao tác:** Chủ phòng đặt mức cọc mặc định cho người mới, chỉnh mức cọc của từng người hoặc miễn cọc, đánh dấu đã nộp với người đã đóng từ trước. Khi một thành viên được duyệt vào phòng (Feature 3), hệ thống tự tạo yêu cầu nộp cọc và gửi thông báo; người đó chuyển khoản cho chủ phòng bằng VietQR, gửi ảnh minh chứng, chủ phòng xác nhận hoặc từ chối kèm lý do. Khi rời phòng (Feature 6), người đã nộp cọc được hỏi đã nhận lại cọc từ chủ nhà chưa; đây là lời nhắc, không chặn việc rời phòng.

    * **Dữ liệu:** lưu mức cọc mặc định của phòng, số tiền, minh chứng và trạng thái cọc của từng thành viên (chưa nộp/chờ xác nhận/đã nộp), câu trả lời về việc nhận lại cọc trong yêu cầu rời phòng. Tiền cọc nằm riêng, không tính vào khoản chi, công nợ và báo cáo tài chính.

    **Nhóm 4 – Việc nhà và lịch trực (Feature 20–22)**

20) **Feature 20: Phân công việc nhà.** Tạo và giao việc nhà cho thành viên.

    * **Thao tác:** Tạo việc (tên, mô tả, hạn, mức ưu tiên), giao người phụ trách, sửa và xóa việc, lọc theo người và trạng thái.

    * **Dữ liệu:** lưu công việc và người được giao.

21) **Feature 21: Lịch luân phiên tự động.** Tự xoay người trực các việc lặp lại.

    * **Thao tác:** Cấu hình việc lặp (đổ rác, lau nhà) và thứ tự xoay vòng theo tuần, tự bỏ qua người đang vắng (dữ liệu từ Feature 5), xem lịch trực các tuần tới.

    * **Dữ liệu:** lưu quy tắc luân phiên và lịch trực đã sinh.

22) **Feature 22: Xác nhận hoàn thành công việc.** Kiểm tra việc nhà đã làm xong thật.

    * **Thao tác:** Nộp kết quả kèm ảnh, người kiểm tra xác nhận hoặc yêu cầu làm lại, thống kê tỷ lệ hoàn thành đúng hạn của từng người.

    * **Dữ liệu:** lưu bằng chứng hoàn thành, kết quả duyệt và lịch sử.

    **Nhóm 5 – Mua sắm và đồ dùng chung (Feature 23–24)**

23) **Feature 23: Danh sách mua sắm chung.** Danh sách đồ cần mua của cả phòng.

    * **Thao tác:** Thêm món cần mua, nhận phụ trách mua, đánh dấu đã mua và ghi giá; có thể tạo luôn khoản chi tương ứng (liên kết Feature 12).

    * **Dữ liệu:** lưu danh sách mua sắm và trạng thái từng món.

24) **Feature 24: Quản lý kho đồ tiêu hao và tài sản chung.** Một màn hình quản lý toàn bộ đồ dùng của phòng, chia hai tab: Đồ tiêu hao (giấy, nước uống, chất tẩy rửa…) và Tài sản (nồi cơm, quạt, máy giặt…).

    * **Thao tác:** Phân quyền: chủ phòng (hoặc người được chủ phòng cấp quyền) thêm/sửa/xóa mặt hàng và tài sản, đặt mức tồn tối thiểu; thành viên chỉ ghi nhận lần dùng hoặc bổ sung và cập nhật tình trạng tài sản. Hệ thống cảnh báo khi đồ tiêu hao sắp hết và tự đẩy sang danh sách mua sắm (Feature 23). Tài sản có ảnh, chủ sở hữu hoặc của chung, vị trí, tình trạng; lọc theo chủ sở hữu và tình trạng.

    * **Dữ liệu:** lưu mặt hàng, số lượng tồn, lịch sử nhập/xuất, thông tin và ảnh tài sản; kiểm tra quyền trước mỗi thao tác thêm/sửa/xóa.

    **Nhóm 6 – Quản trị hệ thống (Feature 25\)**

25) **Feature 25: Quản trị hệ thống.** Các màn hình dành cho quản trị viên.

    * **Thao tác:** Tìm và khóa/mở tài khoản, xem và xử lý nội dung bị báo cáo vi phạm, dashboard thống kê số người dùng, số phòng, số giao dịch.

    * **Dữ liệu:** đọc dữ liệu toàn hệ thống, cập nhật trạng thái tài khoản và nội dung bị báo cáo.

5. **References**

- Flatastic – ứng dụng quản lý việc nhà và chi phí cho người ở chung: https\://www\.flatastic-app.com

- Splitwise – ứng dụng chia tiền nhóm: https\://www\.splitwise.com

- Android Developers – tài liệu phát triển ứng dụng Android: https\://developer.android.com

- Spring Boot – framework xây dựng backend REST API: https\://spring.io/projects/spring-boot

- Spring WebSocket/STOMP – chat nhóm realtime: https\://docs.spring.io/spring-framework/reference/web/websocket.html

- PostgreSQL Documentation: https\://www\.postgresql.org/docs/

- Firebase Cloud Messaging – kênh gửi thông báo đẩy tới Android: https\://firebase.google.com/docs/cloud-messaging

- Gemini API – đọc ảnh hóa đơn ở server: https\://ai.google.dev/gemini-api/docs

- Android deep links – mở ứng dụng từ mã QR mời: https\://developer.android.com/training/app-links/deep-linking

- MPAndroidChart – thư viện biểu đồ cho báo cáo tài chính: https\://github.com/PhilJay/MPAndroidChart

