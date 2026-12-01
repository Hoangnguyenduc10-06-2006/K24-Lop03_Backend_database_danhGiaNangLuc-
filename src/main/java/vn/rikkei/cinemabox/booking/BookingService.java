package vn.rikkei.cinemabox.booking;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.rikkei.cinemabox.common.InvalidStateException;
import vn.rikkei.cinemabox.common.NotEnoughSeatsException;
import vn.rikkei.cinemabox.common.ResourceNotFoundException;
import vn.rikkei.cinemabox.customer.Customer;
import vn.rikkei.cinemabox.customer.CustomerRepository;
import vn.rikkei.cinemabox.payment.PaymentGateway;
import vn.rikkei.cinemabox.showtime.Showtime;
import vn.rikkei.cinemabox.showtime.ShowtimeRepository;

@Service
@Transactional(readOnly = true)
public class BookingService {

    private static final String STATUS_CONFIRMED = "CONFIRMED";
    private static final String STATUS_CANCELLED = "CANCELLED";
    private static final String LEVEL_GOLD = "GOLD";

    private final BookingRepository bookingRepository;
    private final CustomerRepository customerRepository;
    private final ShowtimeRepository showtimeRepository;
    private final PaymentGateway paymentGateway;

    public BookingService(
            BookingRepository bookingRepository,
            CustomerRepository customerRepository,
            ShowtimeRepository showtimeRepository,
            PaymentGateway paymentGateway) {
        this.bookingRepository = bookingRepository;
        this.customerRepository = customerRepository;
        this.showtimeRepository = showtimeRepository;
        this.paymentGateway = paymentGateway;
    }

    public BookingDetailResponse getById(Long id) {
        Booking booking = bookingRepository.findById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy vé id=" + id));
        return BookingDetailResponse.from(booking);
    }

    @Transactional(rollbackFor = Exception.class)
    public BookingResponse create(CreateBookingRequest request) {
        Customer customer = customerRepository.findById(request.customerId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Không tìm thấy khách hàng id=" + request.customerId()));

        // Khoá bi quan mức dòng (SELECT ... FOR UPDATE) trên đúng suất chiếu đang đặt:
        // ngăn bán vượt ghế và không chặn các request đặt vào suất chiếu khác.
        Showtime showtime = showtimeRepository.findByIdForUpdate(request.showtimeId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Không tìm thấy suất chiếu id=" + request.showtimeId()));

        int quantity = request.quantity();
        if (showtime.getAvailableSeats() < quantity) {
            throw new NotEnoughSeatsException(
                    "Suất chiếu id=" + showtime.getId()
                            + " không đủ ghế trống (còn " + showtime.getAvailableSeats()
                            + ", yêu cầu " + quantity + ")");
        }

        long totalAmount = calculateTotalAmount(showtime.getPrice(), quantity, customer.getMemberLevel());

        // Trừ ghế và flush trong transaction hiện tại trước khi gọi cổng thanh toán.
        // Khi PaymentGateway ném PaymentFailedException, transaction sẽ rollback hoàn toàn cập nhật ghế này.
        showtime.setAvailableSeats(showtime.getAvailableSeats() - quantity);
        showtimeRepository.saveAndFlush(showtime);

        String paymentRef = paymentGateway.charge(customer.getId(), totalAmount);

        Booking booking = new Booking();
        booking.setCustomer(customer);
        booking.setShowtime(showtime);
        booking.setQuantity(quantity);
        booking.setTotalAmount(totalAmount);
        booking.setStatus(STATUS_CONFIRMED);
        booking.setPaymentRef(paymentRef);

        Booking saved = bookingRepository.saveAndFlush(booking);
        return BookingResponse.from(saved);
    }

    @Transactional(rollbackFor = Exception.class)
    public BookingResponse cancel(Long id) {
        // Lấy showtimeId dạng vô hướng trước (không nạp Booking vào persistence context),
        // rồi luôn khoá theo thứ tự Showtime -> Booking để chống deadlock với create() và chống huỷ trùng.
        Long showtimeId = bookingRepository.findShowtimeIdById(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy vé id=" + id));

        Showtime showtime = showtimeRepository.findByIdForUpdate(showtimeId)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy suất chiếu id=" + showtimeId));

        Booking booking = bookingRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy vé id=" + id));

        if (!STATUS_CONFIRMED.equals(booking.getStatus())) {
            throw new InvalidStateException(
                    "Không thể huỷ vé id=" + id + " vì đang ở trạng thái " + booking.getStatus());
        }

        booking.setStatus(STATUS_CANCELLED);
        showtime.setAvailableSeats(showtime.getAvailableSeats() + booking.getQuantity());

        bookingRepository.saveAndFlush(booking);
        showtimeRepository.saveAndFlush(showtime);
        return BookingResponse.from(booking);
    }

    /** Tính tổng tiền bằng số nguyên long; khách GOLD giảm 15% và làm tròn xuống tới đồng. */
    private long calculateTotalAmount(long unitPrice, int quantity, String memberLevel) {
        long subtotal = Math.multiplyExact(unitPrice, (long) quantity);
        if (LEVEL_GOLD.equals(memberLevel)) {
            return Math.multiplyExact(subtotal, 85L) / 100L;
        }
        return subtotal;
    }
}
