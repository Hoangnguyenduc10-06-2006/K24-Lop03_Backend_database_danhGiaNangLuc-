package vn.rikkei.cinemabox.movie;

import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import vn.rikkei.cinemabox.booking.BookingDetailResponse;
import vn.rikkei.cinemabox.booking.BookingDetailService;

@RestController
@RequestMapping("/api/bookings")
public class BookingDetailResponseController {



    private final BookingDetailService bookingDetailService;

    public BookingDetailResponseController(BookingDetailService bookingDetailService) {
        this.bookingDetailService = bookingDetailService;
    }

    /** GET /api/bookings/1 */
    @GetMapping("/{id}")
    public BookingDetailResponse getById(@PathVariable Long id) {
        return bookingDetailService.getById(id);
    }
}




