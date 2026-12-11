-- MySQL 8, chỉ SELECT và biến phiên; chạy trên schema đã nhập.
-- Ngày nghiệp vụ địa phương [from_date, to_date); UTC cho timestamps.
-- Kỳ ví dụ tháng 11/2026. Chỉ so sánh KPI của kỳ đã chốt/đêm đã ghi nhận.
SET @from_date = DATE('2026-11-01');
SET @to_date = DATE('2026-12-01');
SET @from_utc = TIMESTAMP(@from_date) - INTERVAL 7 HOUR;
SET @to_utc = TIMESTAMP(@to_date) - INTERVAL 7 HOUR;
SET @today = DATE(UTC_TIMESTAMP() + INTERVAL 7 HOUR);

-- 01. Dashboard trạng thái hiện tại. Không dùng số này thay lịch còn phòng tương lai.
SELECT COUNT(*) AS total_rooms,
       COALESCE(SUM(status = 'AVAILABLE'), 0) AS available_now,
       COALESCE(SUM(status = 'OCCUPIED'), 0) AS occupied_now,
       COALESCE(SUM(status = 'DIRTY'), 0) AS dirty_now,
       COALESCE(SUM(status = 'CLEANING'), 0) AS cleaning_now,
       COALESCE(SUM(status = 'MAINTENANCE'), 0) AS maintenance_now,
       COALESCE(SUM(status = 'INACTIVE'), 0) AS inactive_now
FROM rooms;

-- 02. Khách đến/đi hôm nay; đơn nhiều phòng trả nhiều dòng để thao tác riêng.
SELECT b.booking_code, br.id AS booking_room_id, b.contact_name, b.contact_phone,
       br.status, br.check_in_date, br.check_out_date,
       br.expected_check_in_at, br.expected_check_out_at,
       (br.check_in_date = @today AND br.status = 'CONFIRMED') AS due_to_arrive,
       (br.check_out_date = @today AND br.status = 'CHECKED_IN') AS due_to_depart
FROM booking_rooms br
JOIN bookings b ON b.id = br.booking_id
WHERE (br.check_in_date = @today AND br.status = 'CONFIRMED')
   OR (br.check_out_date = @today AND br.status = 'CHECKED_IN')
ORDER BY br.expected_check_in_at, b.booking_code;

-- 03. Công nợ từng booking. Tổng hợp riêng charges/payments trước JOIN để tránh nhân bản tiền.
WITH charge_totals AS (
  SELECT booking_id, SUM(amount) AS total_due
  FROM booking_charges WHERE status = 'POSTED' GROUP BY booking_id
), payment_totals AS (
  SELECT booking_id,
         SUM(CASE WHEN kind IN ('DEPOSIT','PAYMENT') THEN amount ELSE 0 END) AS collected,
         SUM(CASE WHEN kind = 'REFUND' THEN amount ELSE 0 END) AS refunded
  FROM payment_transactions WHERE status = 'SUCCEEDED' GROUP BY booking_id
)
SELECT b.booking_code, b.status, COALESCE(c.total_due, 0) AS total_due,
       COALESCE(p.collected, 0) AS collected, COALESCE(p.refunded, 0) AS refunded,
       COALESCE(c.total_due, 0) - COALESCE(p.collected, 0) + COALESCE(p.refunded, 0) AS signed_balance,
       GREATEST(COALESCE(c.total_due, 0) - COALESCE(p.collected, 0) + COALESCE(p.refunded, 0), 0) AS remaining_to_pay,
       GREATEST(COALESCE(p.collected, 0) - COALESCE(p.refunded, 0) - COALESCE(c.total_due, 0), 0) AS potential_refund
FROM bookings b
LEFT JOIN charge_totals c ON c.booking_id = b.id
LEFT JOIN payment_totals p ON p.booking_id = b.id;

-- 04. Doanh thu đã ghi nhận theo ngày, tách thuế. Cọc/thu/hoàn không lấy từ đây.
-- ROOM/ROOM_ADJUSTMENT chỉ ghi nhận đêm đã ở; các phí còn lại phải có service_date đúng ngày phát sinh.
SELECT c.service_date,
       SUM(CASE WHEN c.kind IN ('ROOM','ROOM_ADJUSTMENT') THEN c.amount ELSE 0 END) AS room_revenue,
       SUM(CASE WHEN c.kind = 'SERVICE' THEN c.amount ELSE 0 END) AS service_revenue,
       SUM(CASE WHEN c.kind = 'CANCELLATION' THEN c.amount ELSE 0 END) AS cancellation_revenue,
       SUM(CASE WHEN c.kind <> 'TAX' THEN c.amount ELSE 0 END) AS revenue_before_tax,
       SUM(CASE WHEN c.kind = 'TAX' THEN c.amount ELSE 0 END) AS tax_amount
FROM booking_charges c
LEFT JOIN booking_room_nights n ON n.id = c.booking_room_night_id
WHERE c.status = 'POSTED' AND c.service_date >= @from_date AND c.service_date < @to_date
  AND ((c.kind NOT IN ('ROOM','ROOM_ADJUSTMENT') AND c.booking_room_night_id IS NULL)
       OR (n.stay_status = 'STAYED' AND n.recognized_at IS NOT NULL))
GROUP BY c.service_date ORDER BY c.service_date;

-- 05. Dòng tiền thu/hoàn theo ngày nhận tiền ở Việt Nam; không coi cọc là doanh thu lưu trú.
SELECT DATE(paid_at + INTERVAL 7 HOUR) AS local_payment_date,
       SUM(CASE WHEN kind IN ('DEPOSIT','PAYMENT') THEN amount ELSE 0 END) AS gross_collected,
       SUM(CASE WHEN kind = 'REFUND' THEN amount ELSE 0 END) AS refunded,
       SUM(CASE WHEN kind = 'REFUND' THEN -amount ELSE amount END) AS net_collected
FROM payment_transactions
WHERE status = 'SUCCEEDED' AND paid_at >= @from_utc AND paid_at < @to_utc
GROUP BY DATE(paid_at + INTERVAL 7 HOUR) ORDER BY local_payment_date;

-- 06. Occupancy, ADR, RevPAR theo loại phòng. Mẫu số dùng tồn kho lịch sử sau loại bảo trì.
WITH capacity AS (
  SELECT room_type_id, SUM(sellable_rooms) AS available_room_nights
  FROM room_type_inventory
  WHERE stay_date >= @from_date AND stay_date < @to_date
  GROUP BY room_type_id
), occupied AS (
  SELECT inventory_room_type_id AS room_type_id, COUNT(*) AS sold_room_nights
  FROM booking_room_nights
  WHERE stay_date >= @from_date AND stay_date < @to_date
    AND stay_status = 'STAYED' AND recognized_at IS NOT NULL
  GROUP BY inventory_room_type_id
), revenue AS (
  SELECT n.inventory_room_type_id AS room_type_id, SUM(c.amount) AS room_revenue
  FROM booking_charges c JOIN booking_room_nights n ON n.id = c.booking_room_night_id
  WHERE c.status = 'POSTED' AND c.kind IN ('ROOM','ROOM_ADJUSTMENT')
    AND n.stay_status = 'STAYED' AND n.recognized_at IS NOT NULL
    AND n.stay_date >= @from_date AND n.stay_date < @to_date
  GROUP BY n.inventory_room_type_id
)
SELECT rt.code, rt.name,
       COALESCE(cp.available_room_nights, 0) AS available_room_nights,
       COALESCE(o.sold_room_nights, 0) AS sold_room_nights,
       COALESCE(r.room_revenue, 0) AS room_revenue_before_tax,
       ROUND(100.0 * COALESCE(o.sold_room_nights, 0) / NULLIF(cp.available_room_nights, 0), 2) AS occupancy_percent,
       ROUND(COALESCE(r.room_revenue, 0) / NULLIF(o.sold_room_nights, 0), 2) AS adr,
       ROUND(COALESCE(r.room_revenue, 0) / NULLIF(cp.available_room_nights, 0), 2) AS revpar
FROM room_types rt
LEFT JOIN capacity cp ON cp.room_type_id = rt.id
LEFT JOIN occupied o ON o.room_type_id = rt.id
LEFT JOIN revenue r ON r.room_type_id = rt.id
ORDER BY rt.id;

-- 07. Lượt đặt và tỷ lệ hủy theo cohort đơn TẠO trong kỳ (không trộn với kỳ ngày hủy).
SELECT COUNT(*) AS bookings_created,
       COALESCE(SUM(status = 'CANCELLED'), 0) AS fully_cancelled,
       COALESCE(SUM(status = 'NO_SHOW'), 0) AS no_show,
       COALESCE(SUM(status = 'REJECTED'), 0) AS rejected,
       ROUND(100.0 * SUM(status = 'CANCELLED') / NULLIF(COUNT(*), 0), 2) AS cancellation_percent
FROM bookings WHERE created_at >= @from_utc AND created_at < @to_utc;

-- 08. Phòng vật lý sử dụng nhiều nhất: số đêm ở, không đếm trùng các đoạn đổi phòng giữa ngày.
SELECT r.room_number, rt.name AS room_type, COUNT(*) AS stayed_room_nights
FROM room_night_claims cl
JOIN room_allocations a ON a.id = cl.room_allocation_id
JOIN booking_room_nights n ON n.booking_room_id = a.booking_room_id AND n.stay_date = cl.stay_date
JOIN rooms r ON r.id = cl.room_id
JOIN room_types rt ON rt.id = r.room_type_id
WHERE cl.stay_date >= @from_date AND cl.stay_date < @to_date
  AND n.stay_status = 'STAYED' AND n.recognized_at IS NOT NULL
GROUP BY r.id, r.room_number, rt.name ORDER BY stayed_room_nights DESC, r.room_number LIMIT 10;

-- 09. Dịch vụ bán chạy: số lượng và doanh số gốc trước thuế, chưa phân bổ điều chỉnh chung booking.
SELECT s.code, s.name, s.unit,
       SUM(u.quantity) AS quantity_sold,
       SUM(ROUND(u.quantity * u.unit_price_snapshot, 2)) AS sales_before_tax
FROM service_usages u JOIN services s ON s.id = u.service_id
WHERE u.status = 'ACTIVE' AND u.used_at >= @from_utc AND u.used_at < @to_utc
GROUP BY s.id, s.code, s.name, s.unit ORDER BY sales_before_tax DESC LIMIT 10;

-- 10. Khách mới/quay lại theo LƯU TRÚ thực tế, mỗi khách tính một lần trong kỳ.
-- Khách có chuyến đầu trong kỳ và quay lại cũng trong kỳ được xếp nhóm mới của kỳ này.
WITH customer_stays AS (
  SELECT b.customer_id, b.id AS booking_id, MIN(br.actual_check_in_at) AS first_checkin
  FROM bookings b JOIN booking_rooms br ON br.booking_id = b.id
  WHERE br.actual_check_in_at IS NOT NULL
    AND EXISTS (SELECT 1 FROM booking_room_nights n WHERE n.booking_room_id = br.id AND n.stay_status = 'STAYED')
  GROUP BY b.customer_id, b.id
), first_stays AS (
  SELECT customer_id, MIN(first_checkin) AS first_ever_checkin FROM customer_stays GROUP BY customer_id
), period_customers AS (
  SELECT DISTINCT customer_id FROM customer_stays WHERE first_checkin >= @from_utc AND first_checkin < @to_utc
)
SELECT COALESCE(SUM(f.first_ever_checkin >= @from_utc), 0) AS new_staying_customers,
       COALESCE(SUM(f.first_ever_checkin < @from_utc), 0) AS returning_staying_customers
FROM period_customers p JOIN first_stays f ON f.customer_id = p.customer_id;

-- 11. Cảnh báo quá giờ trả/chưa đến. Không đánh NO_SHOW tự động chỉ vì quá giờ tiêu chuẩn.
SELECT b.booking_code, br.id AS booking_room_id, br.status,
       br.expected_check_in_at, br.expected_check_out_at,
       CASE WHEN br.status = 'CHECKED_IN' THEN 'OVERDUE_CHECKOUT' ELSE 'LATE_ARRIVAL' END AS alert_type
FROM booking_rooms br JOIN bookings b ON b.id = br.booking_id
WHERE (br.status = 'CHECKED_IN' AND br.expected_check_out_at < UTC_TIMESTAMP(6))
   OR (br.status = 'CONFIRMED' AND br.expected_check_in_at < UTC_TIMESTAMP(6));

-- 12. Trung bình đánh giá để lọc/sắp xếp phòng. Phòng chưa có đánh giá có average_rating=NULL.
SELECT rt.id, rt.name, COUNT(rv.id) AS review_count, ROUND(AVG(rv.rating), 2) AS average_rating
FROM room_types rt
LEFT JOIN booking_rooms br ON br.room_type_id = rt.id
LEFT JOIN reviews rv ON rv.booking_room_id = br.id AND rv.status = 'PUBLISHED'
GROUP BY rt.id, rt.name;
