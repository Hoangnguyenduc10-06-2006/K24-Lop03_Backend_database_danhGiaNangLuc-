-- 4.2.1. Bảng mã khuyến mãi – tệp sql/fresher/f1_promotions.sql
-- Viết lệnh CREATE TABLE cho bảng promotions lưu mã khuyến mãi. Chỉ tạo bảng
-- mới, không sửa bảng có sẵn.
-- Cột
-- Yêu cầu
-- id
-- Khoá chính, kiểu BIGINT, tự tăng
-- code
-- Bắt buộc, tối đa 20 ký tự, không trùng giữa các mã
-- discount_percent
-- Bắt buộc, số nguyên từ 1 đến 50
-- movie_id
-- Không bắt buộc (để trống là áp dụng cho mọi phim); nếu có thì tham chiếu phim
-- có thật
-- valid_from
-- Bắt buộc, kiểu DATE, ngày bắt đầu hiệu lực
-- valid_to
-- Bắt buộc, kiểu DATE, không được trước valid_from (được bằng)
-- created_at
-- Bắt buộc; khi chèn không truyền giá trị thì tự lấy thời điểm hiện tạ
CREATE TABLE promotions
(
    id               BIGINT AUTO_INCREMENT PRIMARY KEY,
    code             VARCHAR(20) NOT NULL UNIQUE,
    discount_percent INT         NOT NULL CHECK (discount_percent BETWEEN 1 AND 50),
    movie_id         BIGINT,
    valid_from       DATE        NOT NULL,
    valid_to         DATE        NOT NULL CHECK (valid_to >= valid_from),
    created_at       TIMESTAMP   NOT NULL DEFAULT CURRENT_TIMESTAMP,
    CONSTRAINT fk_promotions_movie FOREIGN KEY (movie_id) REFERENCES movies (id)

);