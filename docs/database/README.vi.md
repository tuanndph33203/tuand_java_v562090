# Thiết kế cơ sở dữ liệu quản lý khách sạn

Thiết kế theo toàn bộ nội dung yêu cầu trong file chức năng: **59 bảng, 6 nhóm nghiệp vụ**, dành cho **một khách sạn**, 3 vai trò `ADMIN`, `RECEPTIONIST`, `USER`. Chọn **MySQL 8.0.16 trở lên** để phù hợp backend Spring Boot/Java hiện có và để CHECK được thực thi.

## Các file sử dụng

| File | Mục đích |
|---|---|
| `hotel-management.dbml` | Bản chính để dán vào dbdiagram, có PK, FK, UNIQUE, INDEX, CHECK và ghi chú tiếng Việt |
| `hotel-management.mysql.sql` | Toàn bộ DDL xuất từ DBML; chỉ nhập vào **database trống** |
| `reports.mysql.sql` | Truy vấn dashboard, thu/hoàn tiền, doanh thu, công suất, ADR, RevPAR và các báo cáo khác |
| `validation.json` | Kết quả kiểm tra DBML và xuất SQL |
| `mysql-verification.json` | Kết quả kiểm tra trên MySQL thử nghiệm riêng, khi chạy kiểm chứng |
| `validate-dbml.cjs` | Tạo lại SQL và kiểm tra DBML bằng thư viện chính thức `@dbml/core` |

**Trạng thái dbdiagram:** link người dùng cung cấp trả về “This diagram is private / You don't have access to this diagram” ở phiên trình duyệt của trợ lý. Chưa chỉnh sửa hay lưu được lên sơ đồ đó. Bản DBML trong thư mục này là kết quả có thể nhập ngay; không có dữ liệu cũ nào trên sơ đồ bị ghi đè.

## Đưa vào dbdiagram

1. Đăng nhập tài khoản có quyền sửa sơ đồ tại https://dbdiagram.io/d/6ae8d4e3c7dad92865f11cef.
2. Lưu riêng nội dung DBML cũ nếu trong sơ đồ đã có thiết kế cần giữ.
3. Mở `hotel-management.dbml`, sao chép toàn bộ và dán vào khung mã DBML của sơ đồ.
4. Kiểm tra sơ đồ không báo lỗi cú pháp và lưu bằng chức năng lưu của dbdiagram. Nếu giao diện dùng tự lưu, chờ trạng thái đã lưu.

Không dán file SQL vào khung DBML. `TableGroup` giúp nhận diện nhóm; khả năng hiển thị/thu gọn phụ thuộc phiên bản/gói dbdiagram. Cú pháp theo [tài liệu DBML chính thức](https://dbml.dbdiagram.io/docs/).

## 1. Danh mục bảng và chức năng tương ứng

### Nhóm tài khoản, phân quyền và hồ sơ — 10 bảng

| Bảng | Chức năng |
|---|---|
| `users` | Đăng ký, đăng nhập, cập nhật tên/email/điện thoại/avatar, đổi mật khẩu, trạng thái Active/Locked/Disabled |
| `roles` | Ba vai trò Admin, Receptionist, User |
| `permissions` | Quyền theo API/nghiệp vụ: sửa giá, xác nhận đơn, hủy đơn, hoàn tiền, báo cáo… |
| `user_roles` | Một tài khoản có thể có nhiều vai trò |
| `role_permissions` | Cấp quyền cho từng vai trò |
| `refresh_tokens` | Phiên đăng nhập, refresh JWT, thu hồi khi logout/khóa tài khoản |
| `account_tokens` | Token quên mật khẩu, xác minh email; có hạn và dùng một lần |
| `employees` | Hồ sơ nhân viên, mã nhân viên, thời điểm vào/nghỉ việc |
| `customers` | Hồ sơ khách, gồm khách có tài khoản và khách walk-in |
| `audit_logs` | Ai sửa gì, trước/sau, lý do, thời điểm; theo dõi giá, hủy đơn, hoàn tiền, trạng thái |

### Nhóm khách sạn, phòng và vận hành — 13 bảng

| Bảng | Chức năng |
|---|---|
| `hotel_settings` | Tên, mô tả, địa chỉ, logo, hotline, email, múi giờ, giờ nhận/trả, chính sách cọc/hủy mặc định |
| `system_settings` | Các cấu hình mở rộng không phải chính sách có quan hệ nghiệp vụ |
| `floors` | Tầng, khu vực và thứ tự trên sơ đồ phòng |
| `room_types` | Standard/Superior/Deluxe/Suite/VIP, giá mặc định, diện tích, giường, sức chứa, phòng nổi bật |
| `room_type_images` | Nhiều ảnh cho mỗi loại phòng |
| `amenities` | Danh mục Wifi, TV, điều hòa, bồn tắm, ban công… |
| `room_type_amenities` | Quan hệ nhiều–nhiều loại phòng–tiện nghi, hỗ trợ lọc |
| `rooms` | Phòng vật lý, số phòng, loại phòng, tầng, trạng thái, khoảng thời gian kinh doanh |
| `room_status_history` | Lịch sử trống/đang ở/cần dọn/đang dọn/bảo trì/ngừng sử dụng |
| `work_sessions` | Ca đang làm của lễ tân, tiền đầu ca/cuối ca |
| `maintenance_requests` | Báo hỏng, giao người xử lý, tiến độ và kết quả sửa chữa |
| `room_blocks` | Khoảng ngày khóa phòng bảo trì hoặc tạm ngừng bán |
| `housekeeping_tasks` | Tạo việc dọn, bắt đầu, hoàn tất, lễ tân xác nhận sẵn sàng |

### Nhóm giá, chính sách và khuyến mãi — 8 bảng

| Bảng | Chức năng |
|---|---|
| `deposit_policies` | Cọc cố định/theo %, không cọc, hạn thanh toán, phiên bản |
| `cancellation_policies` | Quyền khách tự hủy, hạn hủy, phí no-show, phiên bản |
| `cancellation_policy_rules` | Các ngưỡng thời gian hủy và phí tương ứng, gồm hủy miễn phí |
| `surcharge_policies` | Nhận sớm, trả muộn, thêm khách/giường, mức cố định/% đêm/theo giờ |
| `rate_rules` | Giá cuối tuần, mùa/lễ/Tết, giảm dài ngày, khoảng hiệu lực và độ ưu tiên |
| `rate_rule_room_types` | Quy tắc giá áp dụng những loại phòng nào |
| `vouchers` | Mã, hạn dùng, %, tiền cố định, trần giảm, điều kiện tiền/loại phòng/ngày ở, quota tổng và mỗi khách |
| `voucher_room_types` | Giới hạn loại phòng được dùng voucher |

### Nhóm đặt phòng và lưu trú — 13 bảng

| Bảng | Chức năng |
|---|---|
| `bookings` | Mã booking, khách đặt, người tạo, online/walk-in/điện thoại, trạng thái, liên hệ chụp tại lúc đặt, yêu cầu đặc biệt, chính sách chấp thuận |
| `booking_rooms` | Từng phòng trong đơn nhiều phòng, ngày/giờ dự kiến và thực tế, người lớn/trẻ em, check-in/check-out riêng |
| `room_type_inventory` | Tồn kho từng loại phòng từng ngày, phòng khóa, phòng đang giữ và đã bán; hàng khóa chống oversell |
| `booking_room_nights` | Giá từng đêm tại lúc đặt, giảm dài ngày, phân bổ voucher, trạng thái giữ chỗ và đêm thực tế đã ở |
| `room_allocations` | Các lần gán/đổi phòng, lịch dự kiến và giờ sử dụng thực tế |
| `room_night_claims` | Khóa duy nhất phòng–ngày, ngăn booking trùng booking/bảo trì |
| `booking_guests` | Danh sách người cùng lưu trú, thông tin xác minh tại chuyến đi |
| `stay_guests` | Người nào ở phòng vật lý nào, từ lúc nào đến lúc nào; theo dõi cả đổi phòng |
| `booking_status_history` | Lịch sử xác nhận/từ chối/hủy/no-show/nhận/trả của đơn và từng phòng |
| `booking_change_requests` | Yêu cầu đổi ngày, đổi phòng, gia hạn/rút ngắn, dữ liệu trước/sau, phản hồi và người duyệt |
| `booking_cancellations` | Hủy cả đơn hoặc từng phòng, lý do, phí hủy/no-show, số hoàn đề xuất |
| `booking_qr_tokens` | QR tra cứu booking có hạn, thu hồi được, không lộ giấy tờ khách |
| `voucher_redemptions` | Giữ lượt/dùng lượt/trả lượt voucher và snapshot giá trị đã giảm |

### Nhóm dịch vụ, tiền và hóa đơn — 8 bảng

| Bảng | Chức năng |
|---|---|
| `service_categories` | Nhóm ăn uống, giặt là, minibar, đưa đón… |
| `services` | Danh mục dịch vụ, đơn vị, giá, thuế, trạng thái kinh doanh |
| `service_usages` | Dịch vụ sử dụng cho booking/phòng cụ thể, số lượng, giá chụp tại lúc dùng, nhân viên ghi nhận |
| `booking_charges` | Sổ khoản phải thu: phòng, dịch vụ, phụ phí, giảm bổ sung, thuế, phí hủy và điều chỉnh |
| `payment_transactions` | Đặt cọc, thu tiền nhiều lần, tiền mặt/chuyển khoản/cổng sandbox, hoàn từng phần và khoản thu gốc |
| `payment_webhook_events` | Callback cổng thanh toán, xác minh chữ ký, trạng thái xử lý, chống nhận trùng |
| `invoices` | Mã hóa đơn, người bán/người mua, số tiền, phát hành, PDF, bản thay thế khi sửa |
| `invoice_lines` | Các dòng chi phí bất biến của hóa đơn, liên kết khoản phải thu gốc |

### Nhóm thông báo và chăm sóc khách — 7 bảng

| Bảng | Chức năng |
|---|---|
| `outbox_events` | Sự kiện booking/thanh toán ghi cùng transaction, worker gửi sau commit và retry |
| `notifications` | Thông báo từng tài khoản, trạng thái đã đọc, liên kết đơn |
| `notification_deliveries` | Gửi in-app/email/WebSocket, địa chỉ nhận, retry, kết quả; gửi được email cho khách chưa có tài khoản |
| `favorites` | Danh sách loại phòng yêu thích của khách |
| `reviews` | Đánh giá sau lưu trú, sao 1–5, kiểm duyệt, phản hồi của khách sạn |
| `support_tickets` | Yêu cầu hỗ trợ, đơn liên quan, người xử lý, trạng thái |
| `support_messages` | Hội thoại hỗ trợ và ghi chú nội bộ |

Dashboard, tìm/lọc/sắp xếp, lịch timeline, tải PDF và đặt lại phòng là truy vấn/quy trình trên các bảng này; không cần tạo một bảng cho mỗi màn hình. Đặt lại tạo booking mới và ghi `rebooked_from_id`, không tái sử dụng trạng thái/giá của đơn cũ.

## 2. Quy ước dữ liệu

- ID: `BIGINT`; tiền: `DECIMAL(15,2)`, không dùng float/double; số lượng dịch vụ có 3 chữ số thập phân để tính kg. VND làm tròn theo quy tắc của ứng dụng/gateway trước khi gửi cổng thanh toán.
- Phạm vi một khách sạn, `hotel_settings.id=1`, một đồng tiền `VND`; API không cho tự ý đổi currency của từng booking/payment.
- `datetime(6)` lưu **UTC**, cấu hình JDBC và worker dùng UTC. `stay_date`, `check_in_date`, `service_date` là ngày theo `Asia/Ho_Chi_Minh`. Giờ cấu hình nhận/trả là giờ địa phương; chuyển sang UTC khi tạo expected timestamps.
- Mọi khoảng ngày là `[from_date, to_date)`. Ví dụ 03/11–05/11 gồm đêm 03 và 04, không gồm đêm 05. Khoảng ngày giá/voucher cũng có cận cuối exclusive.
- Mã booking/nhân viên/khách/hóa đơn/giao dịch là mã nghiệp vụ UNIQUE, độc lập ID.
- `updated_at` được Spring Auditing cập nhật; DEFAULT chỉ điền lúc INSERT, không tự chạy lại khi UPDATE. `version` dùng optimistic locking cho sửa thông thường, không thay khóa tồn kho.
- Các chính sách và giá đã được dùng phải giữ phiên bản/snapshot. Ngừng bán bằng cờ/trạng thái; không xóa cứng phòng, khách, nhân viên, giao dịch hay dữ liệu lịch sử.
- DBML mặc định FK là `NO ACTION`/`RESTRICT`; bảng trung gian xóa quan hệ bằng thao tác có chủ đích. Không cascade xóa lịch sử tài chính.
- Các composite FK ngăn dữ liệu sai đơn: dịch vụ/chi phí/khách/hóa đơn/đánh giá phải thuộc cùng booking. Kiểm tra trạng thái, sức chứa và điều kiện thời gian liên bảng vẫn cần service transaction.
- Với mỗi đêm còn hiệu lực, allocation/claim phải khớp phòng vật lý, loại phòng inventory và khoảng ngày của booking_rooms. Quy tắc này được kiểm tra trong service khi xếp/đổi phòng; các FK riêng lẻ không tự kiểm tra toàn bộ điều kiện chéo.

## 3. Chống đặt trùng: cần cả ràng buộc database và transaction

Chỉ SELECT đếm phòng trống rồi INSERT booking có thể bán trùng khi hai request cùng chạy. Hai tầng bảo vệ trong thiết kế:

1. `room_type_inventory` có PK `(room_type_id, stay_date)`, CHECK `held_rooms + reserved_rooms <= sellable_rooms`. Khóa mọi hàng của kỳ ở bằng `SELECT ... FOR UPDATE`, theo thứ tự `room_type_id, stay_date` thống nhất.
2. `room_night_claims` có PK `(room_id, stay_date)` và CHECK chỉ một nguồn là allocation hoặc block. Sau khi chọn phòng liên tục cho cả kỳ ở, thêm một claim cho mỗi đêm. UNIQUE là lớp chặn cuối khi có cạnh tranh hoặc bảo trì.

Luồng tạo booking trong **một transaction**:

```text
Xác thực số khách, ngày, chính sách và quyền
-> khóa khách nếu cần chống thao tác trùng; khóa voucher nếu có
-> tạo/khóa đầy đủ các hàng inventory theo thứ tự cố định
-> kiểm tra lượng còn bán và tìm phòng vật lý liên tục cho mỗi phòng đặt
-> khóa các rooms được chọn theo id tăng dần; kiểm tra lại claims/blocks
-> tạo bookings + N booking_rooms
-> tạo booking_room_nights (HELD), allocations SCHEDULED, claims
-> tăng held_rooms, giữ lượt voucher, chụp giá và chính sách
-> tạo charges báo giá và outbox
-> COMMIT
```

Hệ thống **tự xếp phòng dự kiến ngay khi giữ chỗ**, lễ tân vẫn được xác nhận/xếp lại. Điều này tránh trường hợp còn đủ số phòng mỗi đêm nhưng không có một phòng liên tục cho cả chuyến do lịch phân mảnh. Chưa tìm được phòng liên tục thì không xác nhận booking; chỉ chấp nhận phương án đổi phòng giữa chuyến nếu đã có quy trình và khách đồng ý. Không dựa riêng vào tồn kho tổng.

Với phòng tương lai, `DIRTY/CLEANING/OCCUPIED` hiện tại không tự động loại toàn bộ ngày tương lai; xét claims và block theo ngày. Với nhận phòng **ngay lúc này**, phải kiểm tra thêm phòng sạch, không có khách hiện tại và không có giao nhau giờ thực tế.

Các luồng thanh toán/xác nhận/hủy/gia hạn/bảo trì dùng cùng thứ tự khóa: voucher nếu liên quan, booking hiện có, inventory tăng dần, rooms tăng dần, khoản thu gốc khi hoàn. Không sửa dữ liệu trước khi đã lấy đủ khóa cần thiết. Dùng retry hữu hạn khi deadlock, giữ nguyên idempotency key.

- Xác nhận: kiểm tra giữ chỗ chưa quá hạn, chuyển HELD sang RESERVED và cập nhật hai bộ đếm cùng transaction. Trường hợp không cọc vẫn có thể cần lễ tân xác nhận trước hạn giữ.
- Hết hạn: worker khóa booking, xác nhận còn PENDING và quá hạn, đổi CANCELLED với bản ghi EXPIRED, giải phóng claims/held/voucher. Không chỉ bỏ qua `hold_expires_at` trong SELECT mà quên giảm bộ đếm. Tiền đến sau hết hạn phải kiểm tra lại chỗ hoặc đưa vào luồng hoàn, không tự hồi sinh đơn.
- Hủy/từ chối/no-show: chỉ nhả các đêm chưa sử dụng và charge tiền phòng tương ứng; giữ đêm đã ở, lịch sử, lý do và phí theo chính sách. Hủy booking có nhiều phòng khóa/xử lý toàn bộ phòng còn hiệu lực một lần; retry không tạo phí hủy lặp.
- Gia hạn/đổi ngày: khóa cả ngày cũ và mới theo cùng thứ tự; kiểm tra chỗ mới, điều chỉnh inventory/claims/nights/charges; lỗi thì rollback toàn bộ.
- Đổi phòng: ghi đoạn allocation mới, đóng giờ thực tế đoạn cũ, chuyển claims cho các đêm liên quan, cập nhật loại tồn kho nếu nâng hạng. Khách đi cùng được đóng/mở `stay_guests`. Phòng cũ chuyển DIRTY. Di chuyển trong cùng ngày dùng giờ thực tế; không tạo thêm một đêm bán chỉ vì có hai đoạn allocation.
- Bảo trì: tạo block và claims cho từng đêm, tăng blocked_rooms/giảm sellable_rooms cùng transaction. Nếu booking đang chiếm chỗ thì từ chối block hoặc chuyển khách trước. Kết thúc sớm chỉ nhả những đêm không còn bị khóa; giữ lịch sử ngày đã bảo trì.
- Ngừng kinh doanh: `sell_until` và tồn kho tương lai phải được cập nhật đồng bộ; xử lý các booking hiện hữu trước. Ngừng bán tạm một khoảng dùng room_blocks.
- Các hàng inventory thiếu ngày phải được tạo an toàn bằng UPSERT với giá trị năng lực đúng rồi khóa lại; không được coi thiếu hàng là “hết phòng” hoặc mặc định có vô hạn phòng.

Số liệu inventory là bảng tổng hợp phục vụ khóa và báo cáo, cần job đối soát với rooms, blocks, booking_room_nights và claims. `reserved_rooms` của **ngày đã qua** không giảm sau checkout, vì đó là lịch sử đêm đã bán; chỉ giải phóng phần chưa sử dụng. `STAYED` mới là số đêm đã thực sự ở, không suy từ bộ đếm reserved.

## 4. Tính giá động và voucher

Cho từng đêm của từng phòng:

1. Lấy `room_types.base_price`.
2. Chọn `NIGHT_OVERRIDE` hợp ngày, thứ, loại phòng, số đêm; chọn `priority DESC, id DESC`. Giá lễ có thể ưu tiên cao hơn cuối tuần. Không cộng hai giá override.
3. Chọn tối đa một `LENGTH_DISCOUNT` hợp lệ theo cùng thứ tự; giảm trên giá sau override, chặn giảm vượt tiền đêm.
4. Xác thực voucher: hiệu lực, kỳ ở, loại phòng, tiền tối thiểu, quota tổng/mỗi khách, kết hợp giảm dài ngày. Chỉ một voucher cho một booking.
5. Tính tổng giảm voucher của phần phòng đủ điều kiện, không vượt phần tiền đó hoặc trần giảm; phân bổ vào từng đêm đủ điều kiện theo tỷ trọng. Phần lẻ làm tròn được xử lý ở đêm cuối để tổng phân bổ khớp redemption.
6. `net_room_amount = nightly_rate - length_discount_amount - voucher_discount_amount`. Chụp giá, rule IDs và khoản giảm vào nights. Tiền thuế/phụ phí là charge riêng, không cộng vào nightly room revenue.

Ví dụ một đêm: giá cơ bản 800.000, override lễ 1.000.000, giảm dài ngày 10%=100.000, phần voucher được phân bổ 90.000 -> tiền phòng trước thuế **810.000 VND**. Charge ROOM là 810.000; không tạo thêm charge -90.000 cho cùng voucher vì sẽ giảm hai lần.

Sau xác nhận không tự định giá lại khi admin sửa giá. Gia hạn hoặc thay đổi theo chính sách mới chỉ tính các đêm bị điều chỉnh và lưu audit; đêm đã ở không sửa. Chính sách đã tham chiếu được giữ nguyên hoặc version mới. Số lần dùng voucher được tính từ RESERVED+REDEEMED, dưới khóa dòng vouchers; hủy có trả lượt hay không phải ghi rõ trong snapshot và thực hiện nhất quán.

Chính sách hủy chọn rule có `min_hours_before_checkin` lớn nhất mà số giờ còn lại thỏa ngưỡng. Mỗi policy phải có ngưỡng 0; ví dụ >=48h phí 0, >=0h phí 50%. Sau giờ check-in dùng nhánh no-show theo quy trình. `%` tính trên **tiền phòng sau giảm, trước thuế** của phần bị hủy; FIRST_NIGHT là tổng tiền đêm đầu của các phòng bị hủy. Phí hủy không được âm, số hoàn còn phụ thuộc tiền đã thu, dịch vụ và khoản nợ khác.

## 5. Trạng thái và check-in/check-out

```text
PENDING -> CONFIRMED -> CHECKED_IN -> CHECKED_OUT
PENDING -> REJECTED / CANCELLED (kể cả hết hạn)
CONFIRMED -> CANCELLED / NO_SHOW
```

Áp dụng ở cấp `booking_rooms`. Đơn tổng `bookings.status` tổng hợp: có phòng đang ở -> CHECKED_IN; chưa ở nhưng có phòng xác nhận -> CONFIRMED; còn chờ và chưa có phòng xác nhận -> PENDING; mọi phòng kết thúc và có phòng đã ở -> CHECKED_OUT. Nếu toàn bộ phòng kết thúc mà chưa phòng nào ở, ưu tiên NO_SHOW nếu có, nếu không CANCELLED nếu có, còn lại REJECTED. Ghi lịch sử trạng thái đơn lẫn từng phòng. Không cho hủy đơn đang ở bằng API hủy trước chuyến; trả sớm phải đi quy trình rút ngắn/checkout.

Phòng vật lý:

```text
AVAILABLE -> OCCUPIED -> DIRTY -> CLEANING -> AVAILABLE
AVAILABLE/DIRTY -> MAINTENANCE -> DIRTY/CLEANING -> AVAILABLE
Ngừng bán theo kế hoạch -> INACTIVE
```

Check-in: khóa booking/rooms, kiểm tra CONFIRMED/cọc đủ/ngày giờ cho phép, phòng AVAILABLE, không block và không chồng lấn thực tế, giấy tờ và sức chứa; ghi actual timestamps, allocations, stay_guests, phụ phí sớm, room/history/outbox cùng transaction.

Check-out từng phòng: ghi nhận các đêm đã thực ở, chốt dịch vụ/phụ phí muộn, tính lại phần chưa dùng nếu trả sớm theo chính sách, kết thúc allocations/stay_guests, chuyển phòng DIRTY và tạo housekeeping task. Trước final checkout của đơn phải chốt công nợ; không thu lặp khoản cọc đã ghi nhận. Có thể cho nợ khi có quyền riêng và ghi lý do. Checkout sớm không xóa dữ liệu đêm bị hủy.

Nhận sớm/trả muộn phải xét **giờ**, không chỉ DATE hoặc PK room/date. Khóa rooms để kiểm tra người đang ở và booking tiếp theo; từ chối nếu ảnh hưởng lịch sau hoặc chuyển phòng trước, không chỉ thu phụ phí rồi cho qua.

## 6. Tiền phải trả, cọc, thanh toán, hoàn và hóa đơn

Nguồn tính toán thống nhất:

```text
Tổng phải thu = SUM(booking_charges.amount WHERE status='POSTED')
Tiền đã thu = SUM(payment_transactions.amount WHERE SUCCEEDED AND kind IN (DEPOSIT,PAYMENT))
Tiền đã hoàn = SUM(payment_transactions.amount WHERE SUCCEEDED AND kind=REFUND)
Thu ròng = Tiền đã thu - Tiền đã hoàn
Công nợ có dấu = Tổng phải thu - Thu ròng
Còn phải trả = MAX(Công nợ có dấu, 0)
Có thể cần hoàn = MAX(-Công nợ có dấu, 0)
```

Cọc là một phần tiền đã thu, không phải dòng giảm giá hoặc doanh thu mới. Hoàn chỉ giảm thu ròng, không tự thay tổng hóa đơn/giảm doanh thu. Khi hủy phải điều chỉnh các charge phòng chưa dùng và thêm phí hủy trước khi xác định số hoàn.

- `source_key` chống tạo charge lặp; `idempotency_key` chống tạo giao dịch lặp; UNIQUE provider transaction và webhook event chống callback trùng. Chúng chưa tự bảo đảm đúng số tiền: service vẫn phải khóa và xác minh đầy đủ.
- Chỉ SUCCEEDED được cộng/trừ công nợ. Không đổi SUCCEEDED về PENDING/FAILED; callback cũ không đảo giao dịch đã thành công. Retry hoàn dùng cùng khóa; giới hạn tổng REFUND PENDING+SUCCEEDED dưới khóa khoản thu gốc.
- Parent của REFUND phải là khoản DEPOSIT/PAYMENT SUCCEEDED cùng booking/currency; không trỏ chính nó, không trỏ REFUND. CHECK/FK chỉ bảo đảm cùng booking và có parent; các điều kiện còn lại do service thực hiện.
- Tiền mặt gắn ca đang mở của đúng người thu. Hoàn theo phân quyền và ghi người phê duyệt. Gateway sandbox xác minh chữ ký, merchant, booking/reference, amount và currency; lưu payload đã lược bỏ dữ liệu nhạy cảm.
- Invoice là snapshot charge khi phát hành; tổng dòng khớp subtotal + tax, không trừ cọc vào total. Thông tin thanh toán hiện tại lấy ledger để ghi phần “đã trả/còn nợ” trên màn hình.
- Chỉ một invoice DRAFT/ISSUED hiệu lực trên mỗi booking; MySQL không có partial UNIQUE cho điều kiện này nên khóa booking khi phát hành/thay thế. Bản ISSUED và lines bất biến. Khi sai: VOID có lý do, tạo revision tiếp theo trỏ bản cũ cùng booking, điều chỉnh charge dưới kiểm soát và phát hành bản thay thế. Không tạo chu kỳ supersedes, không đếm lặp các revision khi báo cáo.
- PDF lưu kho riêng; API kiểm tra chủ booking hoặc nhân viên có quyền trước tải. Đây là hóa đơn nội bộ cho đồ án; chức năng hóa đơn điện tử thực tế cần tích hợp nghiệp vụ riêng.

## 7. Báo cáo và 8 chức năng nổi bật

Không lưu tổng doanh thu hay phần trăm công suất vào một bảng dashboard thủ công. Truy vấn từ dữ liệu nguồn; có thể thêm bảng tổng hợp khi đã cần tối ưu và có quy trình đồng bộ.

| Chỉ số/chức năng | Cách lấy dữ liệu |
|---|---|
| Tổng phòng, trạng thái hiện tại | `rooms`, `room_types`, `floors` |
| Khách đến/đi hôm nay, đơn chờ xác nhận | `booking_rooms` theo ngày/status; join bookings/customer |
| Ca lễ tân, thu tiền trong ca | `work_sessions` + giao dịch CASH SUCCEEDED, trừ REFUND |
| Doanh thu theo thời gian | Charge POSTED theo service_date; chỉ ghi nhận ROOM/ROOM_ADJUSTMENT khi đêm STAYED đã recognized; thuế tách riêng |
| Thu tiền, hoàn tiền | payment SUCCEEDED theo paid_at; không nhầm với doanh thu |
| Lượt đặt, tỷ lệ hủy | bookings tạo trong kỳ, số CANCELLED chia tổng cùng tập; hủy một phần tính riêng booking_rooms |
| Phòng/loại phòng được đặt nhiều | nights STAYED + claims/allocations/room_types; định nghĩa ở đây là số đêm đã sử dụng |
| Dịch vụ bán chạy | service_usages ACTIVE theo used_at, nhóm service, tổng quantity/doanh số |
| Khách mới/quay lại | chuyến có STAYED, thời điểm lưu trú đầu tiên của mỗi customer; tách với tài khoản mới đăng ký |
| Occupancy Rate | đêm phòng STAYED / SUM(inventory.sellable_rooms) x 100% |
| ADR | doanh thu phòng đã ghi nhận sau giảm, trước thuế / số đêm phòng STAYED |
| RevPAR | cùng doanh thu phòng / số đêm phòng sẵn bán |
| Timeline, lịch còn phòng | claims + allocations + blocks + tồn kho theo ngày; không suy từ trạng thái hôm nay |
| Đặt trùng, giá động | PK/UNIQUE, inventory locks, nights snapshots, rules |
| Realtime | outbox ghi cùng nghiệp vụ -> worker -> notifications/deliveries -> WebSocket sau commit |
| QR xác nhận | token hash, hạn dùng, thu hồi; quét bởi lễ tân đã đăng nhập |

**Quy ước báo cáo:** loại phòng bảo trì/ngừng bán khỏi mẫu số đúng từng ngày; không loại DIRTY/CLEANING ngắn hạn một cách tùy tiện. Mẫu số lấy từ lịch sử inventory chứ không nhân số phòng hiện tại với số ngày. Không ghi nhận tiền phòng của đơn hủy/no-show là đêm đã ở; phí hủy/no-show thuộc doanh thu phí, không đưa vào ADR/RevPAR. Chỉ chạy chỉ số kỳ đã chốt; các đêm chưa recognized không tính tử số. Các đêm đã ở miễn phí vẫn là STAYED với doanh thu 0.

## 8. Phân quyền và kiểm tra bắt buộc tại ứng dụng

- ADMIN quản lý nhân viên, phòng, giá, chính sách, cấu hình, báo cáo; quyền hoàn tiền có thể tách riêng.
- RECEPTIONIST xem giá, xử lý booking, nhận/trả phòng, dịch vụ, thu tiền, dọn/bảo trì theo quyền; không mặc định được sửa giá hay quản lý tài khoản.
- USER chỉ xem/sửa đơn thuộc customer liên kết với user của mình; yêu thích/đánh giá/hỗ trợ cũng kiểm tra sở hữu.
- Đánh giá chỉ sau phòng CHECKED_OUT có đêm STAYED; không dựa vào dữ liệu booking_id khách gửi lên. Nhắn hỗ trợ kiểm tra chủ ticket/nhân viên; lọc is_internal ở server.
- Hash password bằng thuật toán password hashing của Spring Security; chỉ lưu hash token, không ghi token thật vào logs. Bảo vệ dữ liệu định danh khách và giới hạn quyền xem.
- CHECK bảo vệ giá trị từng dòng, FK bảo vệ quan hệ. Ràng buộc tổng nhiều dòng, trạng thái chuyển hợp lệ, sức chứa, khoảng thời gian, cùng loại tiền, invoice đang hiệu lực, quota và hoàn tiền cần transaction/service, không thể coi chỉ vẽ ERD là đã giải quyết.

## 9. Tích hợp với backend hiện tại

Đã đối chiếu `backend/src/main/resources/db/migration/V1__init_base_schema.sql`: giữ tên và cấu trúc nền `roles`, `users`, `user_roles`, `refresh_tokens`. `users` có thêm các cột hồ sơ; cần rà soát enum status trong Java và bổ sung RECEPTIONIST cùng permissions.

File SQL ở đây là **full target schema**, không phải V2 sẵn chạy. Không sửa V1 đã chạy, không import full SQL vào database có bảng cũ. Khi triển khai: tạo migration mới dùng ALTER cho các bảng nền, CREATE cho bảng mới, seed ba role/permissions/policies/hotel_settings, backfill customers cho USER và employees cho nhân viên, rồi mới đặt NOT NULL cho dữ liệu yêu cầu.

Tạo chính sách cọc/hủy trước khi INSERT dòng hotel_settings để tham chiếu default policy hợp lệ. Chuyển default sang version mới chỉ ảnh hưởng booking tạo sau; booking cũ giữ policy ID/snapshot đã chấp thuận.

Thứ tự phát triển phù hợp đồ án: tài khoản/RBAC -> phòng/tiện nghi -> chính sách/giá -> đặt phòng + chống trùng -> check-in/out -> dịch vụ/ledger/thanh toán -> hóa đơn -> báo cáo -> realtime/QR/đánh giá/hỗ trợ.

Kiểm tra/tạo lại SQL bằng thư viện chính thức theo [tài liệu @dbml/core](https://dbml.dbdiagram.io/js-module/core/):

```powershell
npm install --prefix scratch/dbml-validation --no-audit --no-fund @dbml/core@11.0.1
node docs/database/validate-dbml.cjs
```

Chạy từ thư mục gốc dự án. Các thư viện và dữ liệu kiểm tra nằm ở scratch, không thay dependency backend và không tác động database khách sạn đang sử dụng.

Đã kiểm chứng DDL trên **MySQL 8.0.30 trong instance thử nghiệm riêng**: tạo đủ bảng/FK/CHECK, chạy 12 truy vấn báo cáo và đạt 15 kiểm tra về khóa phòng, cạnh tranh phòng cuối cùng, số tiền, chủ sở hữu dữ liệu và chống lặp thanh toán. Xem mysql-verification.json. Đây là kiểm tra thiết kế/SQL, chưa thay thế kiểm thử toàn bộ ứng dụng Spring Boot.
