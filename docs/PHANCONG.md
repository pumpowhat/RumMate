# Phân công công việc – RoomMate

Thời gian: **23/11/2026 – 15/1/2027**. Task, ngày bắt đầu/kết thúc và phụ thuộc nằm trên Jira project **RUM**:

- Timeline (Gantt): https://diamondmangamer.atlassian.net/jira/software/projects/RUM/timeline
- Danh sách feature gốc: [proposal.md](proposal.md)
- Thiết kế UI (màu, chữ, component, prototype, tất cả màn hình): [RumMate UI Design](https://claude.ai/artifact/6UMCUNp1tXNCPswxtWTKMw#page-dcb81aee8d83). Màn hình Android phải làm theo thiết kế này.
- Issue GitHub tuần 1: [#2](https://github.com/pumpowhat/RumMate/issues/2) RUM-10 (Nhật), [#3](https://github.com/pumpowhat/RumMate/issues/3) ERD (Nhật), [#4](https://github.com/pumpowhat/RumMate/issues/4) RUM-11 (Khang), [#5](https://github.com/pumpowhat/RumMate/issues/5) ERD (Khang)

## Nguyên tắc

- **Mỗi Task feature có một người phụ trách** và người đó làm cả hai Subtask `[BE]` và `[Android]`, không có ngoại lệ.
- **Việc nền tảng (ERD, dữ liệu mẫu, kiểm thử, báo cáo) chia theo mảng:** mỗi người làm phần thuộc feature của mình, một người tổng hợp (xem mục [Việc nền tảng chia theo mảng](#việc-nền-tảng-chia-theo-mảng)).
- **Đóng góp được tính qua màn hình Android và tính năng.** Vì vậy mỗi người tự làm màn hình (Activity/Compose screen) cho feature của mình, và ai cũng có số feature có màn hình gần bằng nhau (xem bảng khối lượng). Việc backend thuần (ERD, setup, Docker, CI) không thay cho phần màn hình.
- Mỗi người commit và mở PR bằng tài khoản GitHub của chính mình, để lịch sử commit phản ánh đúng phần mình làm.
- Người phụ trách chịu trách nhiệm đến khi PR được merge, kể cả phần ghép nối với feature của người khác.
- Review chéo: PR của ai thì một trong hai bạn còn lại review (xem [CONTRIBUTING.md](../CONTRIBUTING.md)).
- Branch đặt tên theo feature, ví dụ `feat/f12-expense-split`. Nên tách PR backend và PR Android.
- Khi bắt đầu làm thì chuyển task trên Jira sang **In Progress**, khi PR merge thì chuyển sang **Done**.

## Mảng phụ trách chính

| Thành viên | Mảng chính |
| --- | --- |
| **Hoàng Trọng Nghĩa** | Khởi tạo backend, lịch ở, tài chính lõi (khoản chi, khoản thu định kỳ, công nợ, thanh toán, quỹ), rời phòng và nhượng quyền, quản trị hệ thống; tổng hợp ERD và Docker |
| **Nguyễn Hoàng Nhật** | Khởi tạo Android, xác thực, chat realtime, nhận diện hóa đơn (OCR), biểu quyết, sự kiện, sự cố, báo cáo tài chính, kho đồ; tổng hợp báo cáo và slide |
| **Trần Hoài Bảo Khang** | CI, Swagger, guard phân quyền, phòng và thành viên, bảng thông báo, điện nước, việc nhà và lịch trực, mua sắm; tổng hợp kiểm thử E2E |

## Khối lượng

| Thành viên | Feature có màn hình Android | Số | Việc không có màn hình |
| --- | --- | --- | --- |
| Nghĩa | F5, F6, F12, F14, F16, F17, F18, F25, F26 | 9 | RUM-8; tổng hợp RUM-9, RUM-13 |
| Nhật | F1, F7, F9, F10, F11, F13, F19, F24 | 8 | Tổng hợp RUM-14 (RUM-10 là code Android nền tảng) |
| Khang | F2, F3, F4, F8, F15, F20, F21, F22, F23 | 9 | RUM-11; tổng hợp RUM-12 |

Ngoài ra ai cũng làm phần của mình trong RUM-9, RUM-12, RUM-13, RUM-14.

Feature "điểm nhấn" (phần thuật toán, nghiệp vụ khó, nên trình bày khi demo) của mỗi người:

- Nghĩa: F12 chia tiền 4 kiểu, F16 rút gọn số lần chuyển tiền, F6 nhượng quyền chủ phòng
- Nhật: F7 chat realtime, F13 OCR hóa đơn thành khoản chi nháp
- Khang: F3 mời bằng QR, F21 luân phiên bỏ qua người vắng, F15 điện nước bậc thang

## Việc nền tảng chia theo mảng

Mỗi người làm phần thuộc feature của mình trong các việc dưới đây; người tổng hợp gộp lại, kiểm tra thống nhất và chịu trách nhiệm hạn chót.

| Việc | Nghĩa | Nhật | Khang | Tổng hợp |
| --- | --- | --- | --- | --- |
| **RUM-9 ERD và migration** (phần mình nộp trước 27/11) | Lịch ở, khoản chi và phần chia, khoản thu định kỳ, công nợ, thanh toán, quỹ, biên bản tất toán, báo cáo vi phạm | Người dùng và phiên đăng nhập, tin nhắn và đính kèm, biểu quyết, sự kiện, sự cố, hóa đơn OCR, kho đồ và tài sản | Phòng và thành viên, mã mời và yêu cầu tham gia, quyền, thông báo, chỉ số điện nước, việc nhà và lịch trực, mua sắm | Nghĩa |
| **RUM-13 Dữ liệu mẫu cho demo** | Seed khoản chi, công nợ, thanh toán | Seed tin nhắn, ảnh hóa đơn mẫu, kho đồ | Seed phòng 4 người, lịch ở, việc nhà, điện nước | Nghĩa (thêm Dockerfile, compose) |
| **RUM-12 Kiểm thử E2E** | Các bước demo về tiền, rời phòng | Các bước demo về chat, OCR, kho đồ | Các bước demo về phòng, mời QR, lịch trực | Khang |
| **RUM-14 Báo cáo, slide** | Phần feature của mình, kèm ảnh màn hình | Phần feature của mình, kèm ảnh màn hình | Phần feature của mình, kèm ảnh màn hình | Nhật (thêm quay video demo) |

## Lịch chi tiết theo tuần

### Tuần 1 (23/11 – 29/11): Nền tảng

| Jira | Task | Thời gian | Phụ trách |
| --- | --- | --- | --- |
| RUM-8 | Khởi tạo backend NestJS, chọn ORM, PostgreSQL, Docker Compose | 23/11 – 26/11 | Nghĩa |
| RUM-9 | Thiết kế ERD và migration ban đầu (mỗi người phần mình) | 24/11 – 29/11 | Cả nhóm, Nghĩa tổng hợp |
| RUM-10 | Khởi tạo Android: theme, navigation, network layer, DI | 23/11 – 27/11 | Nhật |
| RUM-11 | CI, Swagger, quy ước API, guard JWT và quyền theo phòng | 26/11 – 29/11 | Khang |

### Tuần 2 (30/11 – 6/12)

| Jira | Task | Thời gian | Phụ trách |
| --- | --- | --- | --- |
| RUM-15 | F1 Xác thực tài khoản | 30/11 – 5/12 | Nhật |
| RUM-16 | F2 Quản lý nhóm ở chung | 1/12 – 6/12 | Khang |

Nghĩa tuần này review PR của F1, F2 và thiết kế trước API cho F5, F12 để vào tuần 3 làm ngay.

### Tuần 3 (7/12 – 13/12)

| Jira | Task | Thời gian | Phụ trách |
| --- | --- | --- | --- |
| RUM-17 | F3 Mời và duyệt thành viên (QR) | 7/12 – 11/12 | Khang |
| RUM-18 | F4 Phân quyền thành viên | 7/12 – 12/12 | Khang |
| RUM-19 | F5 Lịch ở và vắng mặt | 7/12 – 12/12 | Nghĩa |
| RUM-21 | F7 Chat nhóm của phòng (kéo dài đến 17/12) | 7/12 – 17/12 | Nhật |

### Tuần 4 (14/12 – 20/12)

| Jira | Task | Thời gian | Phụ trách |
| --- | --- | --- | --- |
| RUM-22 | F8 Bảng thông báo chung | 14/12 – 18/12 | Khang |
| RUM-26 | F12 Ghi nhận và phân bổ khoản chi | 14/12 – 20/12 | Nghĩa |

### Tuần 5 (21/12 – 27/12): cao điểm

| Jira | Task | Thời gian | Phụ trách |
| --- | --- | --- | --- |
| RUM-27 | F13 Nhận diện hóa đơn tự động | 21/12 – 28/12 | Nhật |
| RUM-23 | F9 Biểu quyết trong phòng | 21/12 – 25/12 | Nhật |
| RUM-28 | F14 Khoản thu định kỳ | 21/12 – 25/12 | Nghĩa |
| RUM-30 | F16 Đối soát công nợ | 21/12 – 27/12 | Nghĩa |
| RUM-29 | F15 Tính điện, nước theo chỉ số | 21/12 – 26/12 | Khang |
| RUM-34 | F20 Phân công việc nhà | 21/12 – 25/12 | Khang |

### Tuần 6 (28/12 – 3/1)

| Jira | Task | Thời gian | Phụ trách |
| --- | --- | --- | --- |
| RUM-31 | F17 Xác nhận thanh toán | 28/12 – 2/1 | Nghĩa |
| RUM-32 | F18 Quản lý quỹ chung | 28/12 – 1/1 | Nghĩa |
| RUM-24 | F10 Lịch sự kiện chung | 28/12 – 1/1 | Nhật |
| RUM-25 | F11 Báo cáo sự cố | 28/12 – 2/1 | Nhật |
| RUM-33 | F19 Báo cáo tài chính | 30/12 – 3/1 | Nhật |
| RUM-35 | F21 Lịch luân phiên tự động | 28/12 – 2/1 | Khang |
| RUM-37 | F23 Danh sách mua sắm chung | 28/12 – 1/1 | Khang |

### Tuần 7 (4/1 – 8/1)

| Jira | Task | Thời gian | Phụ trách |
| --- | --- | --- | --- |
| RUM-20 | F6 Rời phòng, tất toán và nhượng quyền chủ phòng | 4/1 – 8/1 | Nghĩa |
| RUM-38 | F24 Kho đồ tiêu hao và tài sản chung | 4/1 – 7/1 | Nhật |
| RUM-39 | F25 Quản trị hệ thống | 4/1 – 8/1 | Nghĩa |
| RUM-36 | F22 Xác nhận hoàn thành công việc | 4/1 – 7/1 | Khang |

### Tuần 8 (8/1 – 15/1): Hoàn thiện

| Jira | Task | Thời gian | Phụ trách |
| --- | --- | --- | --- |
| RUM-12 | Kiểm thử end-to-end theo luồng demo và sửa lỗi | 8/1 – 12/1 | Cả nhóm, Khang tổng hợp |
| RUM-13 | Đóng gói Docker và dữ liệu mẫu cho demo | 10/1 – 13/1 | Cả nhóm, Nghĩa tổng hợp |
| RUM-14 | Báo cáo, slide và video demo | 11/1 – 15/1 | Cả nhóm, Nhật tổng hợp |

## Bàn giao giữa các thành viên

Đây là những điểm một người phải xong để người khác làm tiếp. Trễ ở đây sẽ kéo trễ cả nhóm.

| Ai giao | Cái gì | Hạn | Cho ai, để làm gì |
| --- | --- | --- | --- |
| Cả nhóm | Bảng thuộc mảng của mình (RUM-9) | 27/11 | Nghĩa gộp thành migration chung |
| Nghĩa | Migration chung đã gộp (RUM-9) | 29/11 | Cả nhóm bắt đầu feature |
| Khang | Guard JWT và quyền theo phòng (RUM-11) | 29/11 | Nhật (F1 phát token), cả nhóm bảo vệ API |
| Nhật | API đăng nhập, JWT, refresh token (F1) | 4/12 | Cả nhóm gọi API có xác thực từ app |
| Khang | API phòng và thành viên (F2) | 6/12 | Khang (F3, F4), Nghĩa (F5), Nhật (F7) |
| Nghĩa | API lịch ở, số ngày ở (F5) | 12/12 | Nghĩa (F12 chia theo ngày ở), Khang (F21 bỏ qua người vắng) |
| Nhật | Chat gửi ảnh, thẻ khoản chi trong chat (F7) | 17/12 | Nhật (F9, F13) |
| Nghĩa | API tạo khoản chi và phần chia (F12 BE) | 18/12 | Nhật (F13 tạo khoản chi nháp), Khang (F15, F23) |
| Khang | Quyền quản lý kho đồ (F4) | 12/12 | Nhật (F24) |
| Nghĩa | Số dư công nợ (F16) | 27/12 | Nghĩa (F17, F6) |
| Khang | Lịch trực (F21), danh sách mua sắm (F23) | 2/1 | Nghĩa (F6 gỡ khỏi lịch trực), Nhật (F24 đẩy món sắp hết sang mua sắm) |

## Khi bị trễ

- Tuần 5 và 6 (21/12 – 3/1) có nhiều task chạy song song, lại trùng Giáng sinh và Tết dương lịch. Ai trễ quá 2 ngày thì báo ngay trong nhóm để chia lại.
- Nếu phải cắt bớt, ưu tiên giữ các feature nằm trong luồng demo. Các feature **Low priority** có thể làm gọn hoặc để sau: F8 Bảng thông báo, F10 Lịch sự kiện, F11 Báo cáo sự cố, F18 Quỹ chung.
- Khi đổi người phụ trách hoặc đổi ngày, cập nhật cả Jira và file này.
