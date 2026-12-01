package vn.rikkei.cinemabox.booking;

public record BookingDetailResponse(Long id, Long customerId, Long showtimeId, Integer quantity, Long totalAmount, String status) {
    public static BookingDetailResponse of(Booking booking) {
        return new BookingDetailResponse(booking.getId(), booking.getCustomer().getId(), booking.getShowtime().getId(), booking.getQuantity(), booking.getTotalAmount(), booking.getStatus());
    }


}
