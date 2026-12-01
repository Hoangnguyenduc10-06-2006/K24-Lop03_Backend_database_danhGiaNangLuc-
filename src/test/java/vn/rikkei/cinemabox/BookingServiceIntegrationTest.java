package vn.rikkei.cinemabox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.hamcrest.Matchers.hasItem;
import static org.hamcrest.Matchers.matchesPattern;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.sql.Timestamp;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.support.GeneratedKeyHolder;
import org.springframework.jdbc.support.KeyHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

@SpringBootTest
@AutoConfigureMockMvc
class BookingServiceIntegrationTest {

    private static final long GOLD_CUSTOMER_1 = 1L;
    private static final long STANDARD_CUSTOMER_2 = 2L;
    private static final long GOLD_CUSTOMER_3 = 3L;

    @Autowired
    private MockMvc mvc;

    @Autowired
    private JdbcTemplate jdbcTemplate;

    @Autowired
    private ObjectMapper objectMapper;

    private final List<Long> createdShowtimeIds = new ArrayList<>();

    @AfterEach
    void cleanupTestShowtimes() {
        for (Long showtimeId : createdShowtimeIds) {
            jdbcTemplate.update("DELETE FROM bookings WHERE showtime_id = ?", showtimeId);
            jdbcTemplate.update("DELETE FROM showtimes WHERE id = ?", showtimeId);
        }
        createdShowtimeIds.clear();
    }

    private long createTempShowtime(long price, int availableSeats) {
        KeyHolder keyHolder = new GeneratedKeyHolder();
        jdbcTemplate.update(con -> {
            var ps = con.prepareStatement(
                    "INSERT INTO showtimes (movie_id, room_id, start_time, price, available_seats) VALUES (?, ?, ?, ?, ?)",
                    new String[]{"id"});
            ps.setLong(1, 1L);
            ps.setLong(2, 1L);
            ps.setTimestamp(3, Timestamp.valueOf(LocalDateTime.of(2026, 12, 20, 19, 0)));
            ps.setLong(4, price);
            ps.setInt(5, availableSeats);
            return ps;
        }, keyHolder);
        long id = keyHolder.getKey().longValue();
        createdShowtimeIds.add(id);
        return id;
    }

    private int getAvailableSeats(long showtimeId) {
        Integer seats = jdbcTemplate.queryForObject(
                "SELECT available_seats FROM showtimes WHERE id = ?", Integer.class, showtimeId);
        return seats != null ? seats : -1;
    }

    private int getConfirmedQuantitySum(long showtimeId) {
        Integer sum = jdbcTemplate.queryForObject(
                "SELECT COALESCE(SUM(quantity), 0) FROM bookings WHERE showtime_id = ? AND status = 'CONFIRMED'",
                Integer.class, showtimeId);
        return sum != null ? sum : 0;
    }

    private int getConfirmedWithoutPaymentRefCount(long showtimeId) {
        Integer cnt = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bookings WHERE showtime_id = ? AND status = 'CONFIRMED' AND (payment_ref IS NULL OR TRIM(payment_ref) = '')",
                Integer.class, showtimeId);
        return cnt != null ? cnt : 0;
    }

    private String bookingJson(Object customerId, Object showtimeId, Object quantity) throws Exception {
        var node = objectMapper.createObjectNode();
        if (customerId != null) {
            node.put("customerId", ((Number) customerId).longValue());
        }
        if (showtimeId != null) {
            node.put("showtimeId", ((Number) showtimeId).longValue());
        }
        if (quantity != null) {
            node.put("quantity", ((Number) quantity).intValue());
        }
        return objectMapper.writeValueAsString(node);
    }

    private record CallResult(int status, String errorCode, String body) {}

    private CallResult postBooking(long customerId, long showtimeId, int quantity) throws Exception {
        MvcResult result = mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(customerId, showtimeId, quantity)))
                .andReturn();
        int status = result.getResponse().getStatus();
        String body = result.getResponse().getContentAsString();
        String errorCode = null;
        if (status >= 400 && !body.isBlank()) {
            JsonNode json = objectMapper.readTree(body);
            if (json.hasNonNull("error")) {
                errorCode = json.get("error").asText();
            }
        }
        return new CallResult(status, errorCode, body);
    }

    // ===== 1. Đặt vé hợp lệ cho STANDARD & GOLD =====

    @Test
    void datVe_khachStandard_thanhCongVaTruGheChinhXac() throws Exception {
        long showtimeId = createTempShowtime(80_000L, 10);

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(STANDARD_CUSTOMER_2, showtimeId, 2)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.length()").value(8))
                .andExpect(jsonPath("$.id").isNumber())
                .andExpect(jsonPath("$.customerId").value(STANDARD_CUSTOMER_2))
                .andExpect(jsonPath("$.showtimeId").value(showtimeId))
                .andExpect(jsonPath("$.quantity").value(2))
                .andExpect(jsonPath("$.totalAmount").value(160_000))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.paymentRef").value(matchesPattern("^PAY-[0-9A-F]{8}$")))
                .andExpect(jsonPath("$.createdAt").value(matchesPattern("^\\d{4}-\\d{2}-\\d{2}T\\d{2}:\\d{2}:\\d{2}$")));

        assertThat(getAvailableSeats(showtimeId)).isEqualTo(8);
        assertThat(getConfirmedQuantitySum(showtimeId)).isEqualTo(2);
        assertThat(getConfirmedWithoutPaymentRefCount(showtimeId)).isZero();
    }

    @Test
    void datVe_khachGold_giam15PhanTramLamTronXuongBangSoNguyen() throws Exception {
        // 99_999 * 0.85 = 84_999.15 -> làm tròn xuống = 84_999
        // (99_999 * 3) * 0.85 = 254_997.45 -> làm tròn xuống = 254_997
        long showtimeId = createTempShowtime(99_999L, 5);

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(GOLD_CUSTOMER_1, showtimeId, 1)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value(84_999))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.paymentRef").value(matchesPattern("^PAY-[0-9A-F]{8}$")));

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(GOLD_CUSTOMER_1, showtimeId, 3)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.totalAmount").value(254_997))
                .andExpect(jsonPath("$.status").value("CONFIRMED"));

        assertThat(getAvailableSeats(showtimeId)).isEqualTo(1);
        assertThat(getConfirmedQuantitySum(showtimeId)).isEqualTo(4);
    }

    // ===== 2. Đặt đúng bằng số ghế còn lại & vượt số ghế =====

    @Test
    void datVe_dungBangSoGheConLaiVaDatVuotSoGhe() throws Exception {
        long showtimeId = createTempShowtime(90_000L, 3);

        // Đặt đúng 3 ghế cuối -> 201, available_seats = 0
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(STANDARD_CUSTOMER_2, showtimeId, 3)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.quantity").value(3))
                .andExpect(jsonPath("$.totalAmount").value(270_000))
                .andExpect(jsonPath("$.status").value("CONFIRMED"));

        assertThat(getAvailableSeats(showtimeId)).isZero();

        // Đặt thêm 1 ghế -> 409 NOT_ENOUGH_SEATS, dữ liệu giữ nguyên
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(STANDARD_CUSTOMER_2, showtimeId, 1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("NOT_ENOUGH_SEATS"))
                .andExpect(jsonPath("$.path").value("/api/bookings"));

        assertThat(getAvailableSeats(showtimeId)).isZero();
        assertThat(getConfirmedQuantitySum(showtimeId)).isEqualTo(3);
    }

    // ===== 3. Validate đầu vào & 404 không tồn tại =====

    @Test
    void datVe_saiValidateVaKhongTonTai() throws Exception {
        long showtimeId = createTempShowtime(80_000L, 10);

        // Thiếu cả 3 trường -> 400 VALIDATION_FAILED + details đủ 3 field
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content("{}"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[*].field", hasItem("customerId")))
                .andExpect(jsonPath("$.details[*].field", hasItem("showtimeId")))
                .andExpect(jsonPath("$.details[*].field", hasItem("quantity")));

        // quantity = 0 và quantity = 9 -> 400 VALIDATION_FAILED
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(STANDARD_CUSTOMER_2, showtimeId, 0)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[*].field", hasItem("quantity")));

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(STANDARD_CUSTOMER_2, showtimeId, 9)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[*].field", hasItem("quantity")));

        // customerId không tồn tại -> 404 NOT_FOUND
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(9999L, showtimeId, 1)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));

        // showtimeId không tồn tại -> 404 NOT_FOUND
        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(STANDARD_CUSTOMER_2, 9999L, 1)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));

        assertThat(getAvailableSeats(showtimeId)).isEqualTo(10);
    }

    // ===== 4. Thanh toán bị từ chối (> 1.000.000) -> 402 PAYMENT_FAILED & Rollback =====

    @Test
    void datVe_thanhToanTuChoi_tra402VaRollbackHoanToan() throws Exception {
        // 250_000 * 5 = 1_250_000 > 1_000_000 -> FakePaymentGateway ném PaymentFailedException
        long showtimeId = createTempShowtime(250_000L, 10);

        mvc.perform(post("/api/bookings")
                        .contentType(MediaType.APPLICATION_JSON)
                        .content(bookingJson(STANDARD_CUSTOMER_2, showtimeId, 5)))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.status").value(402))
                .andExpect(jsonPath("$.error").value("PAYMENT_FAILED"))
                .andExpect(jsonPath("$.path").value("/api/bookings"));

        // Xác minh rollback hoàn toàn: số ghế giữ nguyên, không có bất kỳ booking nào được lưu
        assertThat(getAvailableSeats(showtimeId)).isEqualTo(10);
        Integer totalBookings = jdbcTemplate.queryForObject(
                "SELECT COUNT(*) FROM bookings WHERE showtime_id = ?", Integer.class, showtimeId);
        assertThat(totalBookings).isZero();
    }

    // ===== 5. Huỷ vé =====

    @Test
    void huyVe_confirmedThanhCong_huyLan2Tra409_khongTonTaiTra404() throws Exception {
        long showtimeId = createTempShowtime(100_000L, 10);

        CallResult created = postBooking(STANDARD_CUSTOMER_2, showtimeId, 3);
        assertThat(created.status()).isEqualTo(201);
        JsonNode createdJson = objectMapper.readTree(created.body());
        long bookingId = createdJson.get("id").asLong();
        String paymentRef = createdJson.get("paymentRef").asText();
        assertThat(getAvailableSeats(showtimeId)).isEqualTo(7);

        // Huỷ lần 1 -> 200 OK, status = CANCELLED, cộng trả 3 ghế
        mvc.perform(post("/api/bookings/{id}/cancel", bookingId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(8))
                .andExpect(jsonPath("$.id").value(bookingId))
                .andExpect(jsonPath("$.customerId").value(STANDARD_CUSTOMER_2))
                .andExpect(jsonPath("$.showtimeId").value(showtimeId))
                .andExpect(jsonPath("$.quantity").value(3))
                .andExpect(jsonPath("$.totalAmount").value(300_000))
                .andExpect(jsonPath("$.status").value("CANCELLED"))
                .andExpect(jsonPath("$.paymentRef").value(paymentRef));

        assertThat(getAvailableSeats(showtimeId)).isEqualTo(10);

        // Huỷ lần 2 -> 409 INVALID_STATE, không cộng thêm ghế
        mvc.perform(post("/api/bookings/{id}/cancel", bookingId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("INVALID_STATE"))
                .andExpect(jsonPath("$.path").value("/api/bookings/" + bookingId + "/cancel"));

        assertThat(getAvailableSeats(showtimeId)).isEqualTo(10);

        // Huỷ id không tồn tại -> 404 NOT_FOUND
        mvc.perform(post("/api/bookings/9999/cancel"))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.status").value(404))
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    // ===== 6. Ràng buộc DB CHECK (available_seats >= 0) =====

    @Test
    void rangBuocDb_chanCapNhatTrucTiepAvailableSeatsAm() {
        long showtimeId = createTempShowtime(100_000L, 5);

        assertThatThrownBy(() -> jdbcTemplate.update(
                "UPDATE showtimes SET available_seats = -1 WHERE id = ?", showtimeId))
                .isInstanceOf(DataAccessException.class);

        assertThat(getAvailableSeats(showtimeId)).isEqualTo(5);
    }

    // ===== 7. Đa luồng cùng 1 suất chiếu =====

    @Test
    void daLuong_cungMotSuatChieu_banDungSoGheKhongVuotKhongTuChoiNham() throws Exception {
        int initialSeats = 7;
        int totalRequests = 15;
        long showtimeId = createTempShowtime(80_000L, initialSeats);

        ExecutorService pool = Executors.newFixedThreadPool(totalRequests);
        CountDownLatch ready = new CountDownLatch(totalRequests);
        CountDownLatch start = new CountDownLatch(1);

        try {
            List<Future<CallResult>> futures = new ArrayList<>();
            for (int i = 0; i < totalRequests; i++) {
                long customerId = (i % 2 == 0) ? STANDARD_CUSTOMER_2 : GOLD_CUSTOMER_1;
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return postBooking(customerId, showtimeId, 1);
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<CallResult> results = new ArrayList<>();
            for (Future<CallResult> f : futures) {
                results.add(f.get(20, TimeUnit.SECONDS));
            }

            long createdCount = results.stream().filter(r -> r.status() == 201).count();
            long notEnoughCount = results.stream()
                    .filter(r -> r.status() == 409 && "NOT_ENOUGH_SEATS".equals(r.errorCode()))
                    .count();

            assertThat(createdCount).isEqualTo(initialSeats);
            assertThat(notEnoughCount).isEqualTo(totalRequests - initialSeats);
            assertThat(createdCount + notEnoughCount).isEqualTo(totalRequests);

            int remainingSeats = getAvailableSeats(showtimeId);
            int confirmedQty = getConfirmedQuantitySum(showtimeId);
            assertThat(remainingSeats).isZero();
            assertThat(initialSeats).isEqualTo(remainingSeats + confirmedQty);
            assertThat(getConfirmedWithoutPaymentRefCount(showtimeId)).isZero();
        } finally {
            pool.shutdownNow();
        }
    }

    // ===== 8a. Đa luồng 2 suất chiếu khác nhau =====

    @Test
    void daLuong_haiSuatChieuKhacNhau_docLapVaNhatQuan() throws Exception {
        int seatsA = 4;
        int seatsB = 5;
        long showtimeA = createTempShowtime(90_000L, seatsA);
        long showtimeB = createTempShowtime(95_000L, seatsB);

        int threadsPerShowtime = 8;
        int totalThreads = threadsPerShowtime * 2;
        ExecutorService pool = Executors.newFixedThreadPool(totalThreads);
        CountDownLatch ready = new CountDownLatch(totalThreads);
        CountDownLatch start = new CountDownLatch(1);

        try {
            List<Future<CallResult>> futuresA = new ArrayList<>();
            List<Future<CallResult>> futuresB = new ArrayList<>();

            for (int i = 0; i < threadsPerShowtime; i++) {
                futuresA.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return postBooking(STANDARD_CUSTOMER_2, showtimeA, 1);
                }));
                futuresB.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return postBooking(GOLD_CUSTOMER_1, showtimeB, 1);
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<CallResult> resultsA = new ArrayList<>();
            List<CallResult> resultsB = new ArrayList<>();
            for (Future<CallResult> f : futuresA) {
                resultsA.add(f.get(20, TimeUnit.SECONDS));
            }
            for (Future<CallResult> f : futuresB) {
                resultsB.add(f.get(20, TimeUnit.SECONDS));
            }

            assertThat(resultsA.stream().filter(r -> r.status() == 201).count()).isEqualTo(seatsA);
            assertThat(resultsA.stream()
                    .filter(r -> r.status() == 409 && "NOT_ENOUGH_SEATS".equals(r.errorCode())).count())
                    .isEqualTo(threadsPerShowtime - seatsA);

            assertThat(resultsB.stream().filter(r -> r.status() == 201).count()).isEqualTo(seatsB);
            assertThat(resultsB.stream()
                    .filter(r -> r.status() == 409 && "NOT_ENOUGH_SEATS".equals(r.errorCode())).count())
                    .isEqualTo(threadsPerShowtime - seatsB);

            assertThat(getAvailableSeats(showtimeA)).isZero();
            assertThat(seatsA).isEqualTo(getAvailableSeats(showtimeA) + getConfirmedQuantitySum(showtimeA));
            assertThat(getConfirmedWithoutPaymentRefCount(showtimeA)).isZero();

            assertThat(getAvailableSeats(showtimeB)).isZero();
            assertThat(seatsB).isEqualTo(getAvailableSeats(showtimeB) + getConfirmedQuantitySum(showtimeB));
            assertThat(getConfirmedWithoutPaymentRefCount(showtimeB)).isZero();
        } finally {
            pool.shutdownNow();
        }
    }

    // ===== 8b. Đa luồng lẫn request thanh toán bị từ chối (> 1.000.000) =====

    @Test
    void daLuong_lanRequestThanhToanLoi_dungMaTrangThaiVaBatBienDuLieu() throws Exception {
        // Giá 1.100.000 đ/vé, 5 ghế:
        // - 4 request GOLD (qty=1) -> 935.000 <= 1.000.000 -> chắc chắn 201 (tốn 4 ghế, luôn còn >= 1 ghế)
        // - 3 request STANDARD (qty=1) -> 1.100.000 > 1.000.000 -> chắc chắn 402 PAYMENT_FAILED + rollback
        // - 3 request GOLD (qty=6) -> vượt quá số ghế ban đầu -> chắc chắn 409 NOT_ENOUGH_SEATS
        int initialSeats = 5;
        long showtimeId = createTempShowtime(1_100_000L, initialSeats);

        int totalThreads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(totalThreads);
        CountDownLatch ready = new CountDownLatch(totalThreads);
        CountDownLatch start = new CountDownLatch(1);

        try {
            List<Future<CallResult>> futures = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return postBooking(GOLD_CUSTOMER_1, showtimeId, 1);
                }));
            }
            for (int i = 0; i < 3; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return postBooking(STANDARD_CUSTOMER_2, showtimeId, 1);
                }));
            }
            for (int i = 0; i < 3; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return postBooking(GOLD_CUSTOMER_3, showtimeId, 6);
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<CallResult> results = new ArrayList<>();
            for (Future<CallResult> f : futures) {
                results.add(f.get(20, TimeUnit.SECONDS));
            }

            long count201 = results.stream().filter(r -> r.status() == 201).count();
            long count402 = results.stream()
                    .filter(r -> r.status() == 402 && "PAYMENT_FAILED".equals(r.errorCode())).count();
            long count409 = results.stream()
                    .filter(r -> r.status() == 409 && "NOT_ENOUGH_SEATS".equals(r.errorCode())).count();

            assertThat(count201).isEqualTo(4);
            assertThat(count402).isEqualTo(3);
            assertThat(count409).isEqualTo(3);

            int remainingSeats = getAvailableSeats(showtimeId);
            int confirmedQty = getConfirmedQuantitySum(showtimeId);
            assertThat(remainingSeats).isEqualTo(1);
            assertThat(confirmedQty).isEqualTo(4);
            assertThat(initialSeats).isEqualTo(remainingSeats + confirmedQty);
            assertThat(getConfirmedWithoutPaymentRefCount(showtimeId)).isZero();
        } finally {
            pool.shutdownNow();
        }
    }

    // ===== 8c. Đa luồng tranh ghế cạn (về 0) lẫn thanh toán lỗi =====

    @Test
    void daLuong_tranhGheVeKhongLanThanhToanLoi_khongTuChoiNhamKhachHopLe() throws Exception {
        // 4 ghế, giá 1.100.000:
        // - 6 request GOLD (qty=1 -> 935.000): phải bán được ĐỦ 4 vé (không bị request 402 chiếm chỗ làm từ chối nhầm)
        // - 4 request STANDARD (qty=1 -> 1.100.000): trả 402 (nếu còn ghế khi kiểm tra) hoặc 409 (nếu hết ghế)
        int initialSeats = 4;
        long showtimeId = createTempShowtime(1_100_000L, initialSeats);

        int totalThreads = 10;
        ExecutorService pool = Executors.newFixedThreadPool(totalThreads);
        CountDownLatch ready = new CountDownLatch(totalThreads);
        CountDownLatch start = new CountDownLatch(1);

        try {
            List<Future<CallResult>> goldFutures = new ArrayList<>();
            List<Future<CallResult>> standardFutures = new ArrayList<>();

            for (int i = 0; i < 6; i++) {
                goldFutures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return postBooking(GOLD_CUSTOMER_1, showtimeId, 1);
                }));
            }
            for (int i = 0; i < 4; i++) {
                standardFutures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    return postBooking(STANDARD_CUSTOMER_2, showtimeId, 1);
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<CallResult> goldResults = new ArrayList<>();
            for (Future<CallResult> f : goldFutures) {
                goldResults.add(f.get(20, TimeUnit.SECONDS));
            }
            List<CallResult> standardResults = new ArrayList<>();
            for (Future<CallResult> f : standardFutures) {
                standardResults.add(f.get(20, TimeUnit.SECONDS));
            }

            assertThat(goldResults.stream().filter(r -> r.status() == 201).count()).isEqualTo(initialSeats);
            assertThat(goldResults.stream()
                    .filter(r -> r.status() == 409 && "NOT_ENOUGH_SEATS".equals(r.errorCode())).count())
                    .isEqualTo(2);

            assertThat(standardResults).allSatisfy(r ->
                    assertThat(r.status()).isIn(402, 409));

            int remainingSeats = getAvailableSeats(showtimeId);
            int confirmedQty = getConfirmedQuantitySum(showtimeId);
            assertThat(remainingSeats).isZero();
            assertThat(initialSeats).isEqualTo(remainingSeats + confirmedQty);
            assertThat(getConfirmedWithoutPaymentRefCount(showtimeId)).isZero();
        } finally {
            pool.shutdownNow();
        }
    }

    // ===== 9. Bonus: Đa luồng huỷ trùng cùng 1 vé =====

    @Test
    void daLuong_huyTrungCungMotVe_chiHoanGheDungMotLan() throws Exception {
        long showtimeId = createTempShowtime(100_000L, 10);
        CallResult created = postBooking(STANDARD_CUSTOMER_2, showtimeId, 3);
        assertThat(created.status()).isEqualTo(201);
        long bookingId = objectMapper.readTree(created.body()).get("id").asLong();
        assertThat(getAvailableSeats(showtimeId)).isEqualTo(7);

        int threads = 6;
        ExecutorService pool = Executors.newFixedThreadPool(threads);
        CountDownLatch ready = new CountDownLatch(threads);
        CountDownLatch start = new CountDownLatch(1);

        try {
            List<Future<CallResult>> futures = new ArrayList<>();
            for (int i = 0; i < threads; i++) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await();
                    MvcResult res = mvc.perform(post("/api/bookings/{id}/cancel", bookingId)).andReturn();
                    int status = res.getResponse().getStatus();
                    String body = res.getResponse().getContentAsString();
                    String err = status >= 400 ? objectMapper.readTree(body).get("error").asText() : null;
                    return new CallResult(status, err, body);
                }));
            }

            assertThat(ready.await(5, TimeUnit.SECONDS)).isTrue();
            start.countDown();

            List<CallResult> results = new ArrayList<>();
            for (Future<CallResult> f : futures) {
                results.add(f.get(20, TimeUnit.SECONDS));
            }

            assertThat(results.stream().filter(r -> r.status() == 200).count()).isEqualTo(1);
            assertThat(results.stream()
                    .filter(r -> r.status() == 409 && "INVALID_STATE".equals(r.errorCode())).count())
                    .isEqualTo(threads - 1);
            assertThat(getAvailableSeats(showtimeId)).isEqualTo(10);
        } finally {
            pool.shutdownNow();
        }
    }
}
