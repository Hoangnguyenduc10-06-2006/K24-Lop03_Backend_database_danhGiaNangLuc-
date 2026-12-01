package vn.rikkei.cinemabox;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.sql.ResultSetMetaData;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
class Phase1SqlTest {

    @Autowired
    private JdbcTemplate jdbcTemplate;

    private String readSql(String relativePath) throws Exception {
        return Files.readString(Path.of(relativePath), StandardCharsets.UTF_8);
    }

    private QueryResult runSelect(String relativePath) throws Exception {
        String sql = readSql(relativePath);
        List<String> columns = new ArrayList<>();
        List<Map<String, Object>> rows = jdbcTemplate.query(sql, rs -> {
            ResultSetMetaData meta = rs.getMetaData();
            int count = meta.getColumnCount();
            for (int i = 1; i <= count; i++) {
                columns.add(meta.getColumnLabel(i).toLowerCase());
            }
            List<Map<String, Object>> result = new ArrayList<>();
            while (rs.next()) {
                Map<String, Object> row = new LinkedHashMap<>();
                for (int i = 1; i <= count; i++) {
                    row.put(meta.getColumnLabel(i).toLowerCase(), rs.getObject(i));
                }
                result.add(row);
            }
            return result;
        });
        return new QueryResult(columns, rows);
    }

    private record QueryResult(List<String> columns, List<Map<String, Object>> rows) {}

    @Test
    @Transactional
    void i1_phimDai_locDungTheLoaiThoiLuongVaSapXep() throws Exception {
        // Thêm dữ liệu biên: DRAMA dưới 100p (phải bị loại), COMEDY đúng 100p (phải được chọn),
        // và phim trùng thời lượng 110p để kiểm tra sắp xếp title ASC.
        jdbcTemplate.update(
                "INSERT INTO movies (title, genre, duration_min, age_rating, release_date) VALUES (?, ?, ?, ?, ?)",
                "Phim Ngắn Chính Kịch", "DRAMA", 99, "T13", "2026-11-01");
        jdbcTemplate.update(
                "INSERT INTO movies (title, genre, duration_min, age_rating, release_date) VALUES (?, ?, ?, ?, ?)",
                "Hài Đúng 100 Phút", "COMEDY", 100, "T13", "2026-11-01");
        jdbcTemplate.update(
                "INSERT INTO movies (title, genre, duration_min, age_rating, release_date) VALUES (?, ?, ?, ?, ?)",
                "Anh Em Nhà Hài", "COMEDY", 110, "T13", "2026-11-01");

        QueryResult result = runSelect("sql/intern/i1_phim_dai.sql");

        assertThat(result.columns()).containsExactly("title", "genre", "duration_min");
        assertThat(result.rows()).extracting(r -> r.get("title")).containsExactly(
                "Lời Hứa Năm Ấy",
                "Anh Em Nhà Hài",
                "Ba Chàng Ngốc Ở Đà Lạt",
                "Nụ Cười Mùa Thu",
                "Hài Đúng 100 Phút");
    }

    @Test
    @Transactional
    void i2_suatTheoGia_dungKhoangGiaConGheVaSapXep() throws Exception {
        // Thêm suất trùng giá 100.000 nhưng sớm hơn để kiểm tra tie-breaker start_time ASC
        jdbcTemplate.update(
                "INSERT INTO showtimes (movie_id, room_id, start_time, price, available_seats) VALUES (?, ?, ?, ?, ?)",
                1, 2, "2026-12-04 18:00:00", 100000, 1);

        QueryResult result = runSelect("sql/intern/i2_suat_theo_gia.sql");

        assertThat(result.columns()).containsExactly("title", "room_name", "start_time", "price");
        assertThat(result.rows()).hasSize(4);
        assertThat(result.rows()).extracting(r -> ((Number) r.get("price")).longValue())
                .containsExactly(110000L, 100000L, 100000L, 90000L);
        assertThat(result.rows()).extracting(r -> r.get("title")).containsExactly(
                "Cuộc Đua Cuối Cùng",
                "Biệt Đội Sấm Sét",
                "Hành Tinh Cát Đỏ",
                "Ngôi Nhà Trong Sương");
        assertThat(result.rows()).extracting(r -> r.get("room_name")).containsExactly(
                "Phòng 1",
                "Phòng 2",
                "Phòng 1",
                "Phòng 3");
    }

    @Test
    void i3_veDaHuy_dungCotVaThuTuGanNhatTruoc() throws Exception {
        QueryResult result = runSelect("sql/intern/i3_ve_da_huy.sql");

        assertThat(result.columns()).containsExactly("booking_id", "full_name", "email", "title", "created_at");
        assertThat(result.rows()).hasSize(2);
        assertThat(result.rows()).extracting(r -> ((Number) r.get("booking_id")).longValue())
                .containsExactly(8L, 3L);
        assertThat(result.rows().get(0).get("full_name")).isEqualTo("Phạm Thu Dung");
        assertThat(result.rows().get(0).get("email")).isEqualTo("dung.pham@example.com");
        assertThat(result.rows().get(0).get("title")).isEqualTo("Ba Chàng Ngốc Ở Đà Lạt");
        assertThat(result.rows().get(1).get("full_name")).isEqualTo("Nguyễn Văn An");
        assertThat(result.rows().get(1).get("title")).isEqualTo("Hành Tinh Cát Đỏ");
    }

    @Test
    void f1_promotions_chanDuLieuSaiVaChoPhepDuLieuDung() throws Exception {
        String ddl = readSql("sql/fresher/f1_promotions.sql");
        jdbcTemplate.execute("DROP TABLE IF EXISTS promotions");
        try {
            jdbcTemplate.execute(ddl);

            // 1. Hợp lệ: movie_id = NULL, không truyền created_at
            jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to) VALUES (?, ?, ?, ?, ?)",
                    "ALL10", 10, null, "2026-12-01", "2026-12-31");

            // 2. Hợp lệ biên: valid_to == valid_from, discount_percent = 1, movie_id có thật
            jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to) VALUES (?, ?, ?, ?, ?)",
                    "ONE_DAY_MIN", 1, 1, "2026-12-10", "2026-12-10");

            // 3. Hợp lệ biên: code đúng 20 ký tự, discount_percent = 50
            jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to) VALUES (?, ?, ?, ?, ?)",
                    "12345678901234567890", 50, 2, "2026-12-01", "2026-12-05");

            List<Map<String, Object>> inserted = jdbcTemplate.queryForList("SELECT * FROM promotions ORDER BY id ASC");
            assertThat(inserted).hasSize(3);
            assertThat(((Number) inserted.get(0).get("ID")).longValue()).isEqualTo(1L);
            assertThat(((Number) inserted.get(1).get("ID")).longValue()).isEqualTo(2L);
            assertThat(inserted.get(0).get("CREATED_AT")).isNotNull();

            // 4. Sai: code NULL
            assertThatThrownBy(() -> jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to) VALUES (?, ?, ?, ?, ?)",
                    null, 10, null, "2026-12-01", "2026-12-05"))
                    .isInstanceOf(DataAccessException.class);

            // 5. Sai: code rỗng / khoảng trắng
            assertThatThrownBy(() -> jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to) VALUES (?, ?, ?, ?, ?)",
                    "   ", 10, null, "2026-12-01", "2026-12-05"))
                    .isInstanceOf(DataAccessException.class);

            // 6. Sai: code dài hơn 20 ký tự
            assertThatThrownBy(() -> jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to) VALUES (?, ?, ?, ?, ?)",
                    "123456789012345678901", 10, null, "2026-12-01", "2026-12-05"))
                    .isInstanceOf(DataAccessException.class);

            // 7. Sai: trùng code
            assertThatThrownBy(() -> jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to) VALUES (?, ?, ?, ?, ?)",
                    "ALL10", 15, null, "2026-12-01", "2026-12-05"))
                    .isInstanceOf(DataAccessException.class);

            // 8. Sai: discount_percent = 0, 51, NULL
            assertThatThrownBy(() -> jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to) VALUES (?, ?, ?, ?, ?)",
                    "DISC0", 0, null, "2026-12-01", "2026-12-05"))
                    .isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to) VALUES (?, ?, ?, ?, ?)",
                    "DISC51", 51, null, "2026-12-01", "2026-12-05"))
                    .isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to) VALUES (?, ?, ?, ?, ?)",
                    "DISCNULL", null, null, "2026-12-01", "2026-12-05"))
                    .isInstanceOf(DataAccessException.class);

            // 9. Sai: movie_id không tồn tại
            assertThatThrownBy(() -> jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to) VALUES (?, ?, ?, ?, ?)",
                    "BADMOVIE", 10, 9999, "2026-12-01", "2026-12-05"))
                    .isInstanceOf(DataAccessException.class);

            // 10. Sai: valid_to < valid_from
            assertThatThrownBy(() -> jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to) VALUES (?, ?, ?, ?, ?)",
                    "BADDATE", 10, null, "2026-12-10", "2026-12-09"))
                    .isInstanceOf(DataAccessException.class);

            // 11. Sai: valid_from / valid_to / created_at NULL
            assertThatThrownBy(() -> jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to) VALUES (?, ?, ?, ?, ?)",
                    "NULLFROM", 10, null, null, "2026-12-10"))
                    .isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to) VALUES (?, ?, ?, ?, ?)",
                    "NULLTO", 10, null, "2026-12-10", null))
                    .isInstanceOf(DataAccessException.class);
            assertThatThrownBy(() -> jdbcTemplate.update(
                    "INSERT INTO promotions (code, discount_percent, movie_id, valid_from, valid_to, created_at) VALUES (?, ?, ?, ?, ?, ?)",
                    "NULLCREATED", 10, null, "2026-12-01", "2026-12-10", null))
                    .isInstanceOf(DataAccessException.class);
        } finally {
            jdbcTemplate.execute("DROP TABLE IF EXISTS promotions");
        }
    }

    @Test
    @Transactional
    void f2_doanhThuTheoPhong_khongDemTrungSuatVaHienPhongChuaCoVe() throws Exception {
        // Thêm 2 phòng chưa có doanh thu: 1 phòng không có suất, 1 phòng có 1 suất nhưng chỉ có vé CANCELLED
        jdbcTemplate.update("INSERT INTO rooms (name, total_seats) VALUES (?, ?)", "Phòng Trống B", 50);
        jdbcTemplate.update("INSERT INTO rooms (name, total_seats) VALUES (?, ?)", "Phòng Trống A", 50);
        Long roomAId = jdbcTemplate.queryForObject("SELECT id FROM rooms WHERE name = 'Phòng Trống A'", Long.class);
        jdbcTemplate.update(
                "INSERT INTO showtimes (movie_id, room_id, start_time, price, available_seats) VALUES (?, ?, ?, ?, ?)",
                1, roomAId, "2026-12-07 10:00:00", 80000, 50);
        Long showtimeId = jdbcTemplate.queryForObject(
                "SELECT id FROM showtimes WHERE room_id = ?", Long.class, roomAId);
        jdbcTemplate.update(
                "INSERT INTO bookings (customer_id, showtime_id, quantity, total_amount, status) VALUES (?, ?, ?, ?, ?)",
                1, showtimeId, 2, 160000, "CANCELLED");

        QueryResult result = runSelect("sql/fresher/f2_doanh_thu_theo_phong.sql");

        assertThat(result.columns()).containsExactly("room_name", "so_suat", "doanh_thu");
        assertThat(result.rows()).hasSize(6);

        assertThat(result.rows()).extracting(r -> r.get("room_name")).containsExactly(
                "Phòng IMAX",
                "Phòng 1",
                "Phòng 3",
                "Phòng 2",
                "Phòng Trống A",
                "Phòng Trống B");
        assertThat(result.rows()).extracting(r -> ((Number) r.get("so_suat")).longValue())
                .containsExactly(4L, 4L, 3L, 3L, 1L, 0L);
        assertThat(result.rows()).extracting(r -> ((Number) r.get("doanh_thu")).longValue())
                .containsExactly(1254000L, 1090000L, 451500L, 415000L, 0L, 0L);
    }

    @Test
    @Transactional
    void f3_phimBanChay_chiTinhConfirmedVaTu2LuotTroLen() throws Exception {
        // Thêm 1 lượt CONFIRMED nữa cho movie 4 (showtime 7, qty 1) để tổng vé = 3 (bằng movie 3)
        // kiểm tra tie-breaker title ASC ("Ngôi Nhà Trong Sương" đứng trước "Nụ Cười Mùa Thu")
        jdbcTemplate.update(
                "INSERT INTO bookings (customer_id, showtime_id, quantity, total_amount, status) VALUES (?, ?, ?, ?, ?)",
                2, 7, 1, 90000, "CONFIRMED");

        QueryResult result = runSelect("sql/fresher/f3_phim_ban_chay.sql");

        assertThat(result.columns()).containsExactly("title", "so_luot_dat", "tong_ve");
        assertThat(result.rows()).extracting(r -> r.get("title")).containsExactly(
                "Biệt Đội Sấm Sét",
                "Hành Tinh Cát Đỏ",
                "Ngôi Nhà Trong Sương",
                "Nụ Cười Mùa Thu");
        assertThat(result.rows()).extracting(r -> ((Number) r.get("so_luot_dat")).longValue())
                .containsExactly(3L, 2L, 2L, 2L);
        assertThat(result.rows()).extracting(r -> ((Number) r.get("tong_ve")).longValue())
                .containsExactly(9L, 8L, 3L, 3L);
    }
}
