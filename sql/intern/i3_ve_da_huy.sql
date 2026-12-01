-- I3. Danh sách vé đã huỷ (xem đề). Viết MỘT câu SELECT bên dưới, kết thúc bằng dấu ;
SELECT b.id AS booking_id,c.full_name as full_name, c.EMAIL as email , m.title as title,b.CREATED_AT as CREATED_AT
FROM bookings b
         JOIN customers c ON b.customer_id = c.id
         JOIN showtimes s ON b.showtime_id = s.id
         JOIN movies m ON s.movie_id = m.id
WHERE  b.status = 'CANCELLED'
ORDER BY b.CREATED_AT DESC ;