package com.example.hotelmanagement.modules.booking;

import com.example.hotelmanagement.common.api.ApiResponse;
import com.example.hotelmanagement.modules.booking.OnlineBookingService.Rebook;
import com.example.hotelmanagement.modules.booking.UserBookingManagementService.Dates;
import com.example.hotelmanagement.modules.booking.UserBookingManagementService.ReviewInput;
import com.example.hotelmanagement.modules.invoice.InvoiceService;

import lombok.RequiredArgsConstructor;

import org.springframework.http.*;
import org.springframework.web.bind.annotation.*;

@RestController
@RequestMapping("/api/v1")
@RequiredArgsConstructor
public class UserBookingManagementController {
    private final UserBookingManagementService service;
    private final OnlineBookingService online;
    private final InvoiceService invoices;

    @PostMapping("/bookings/{id}/change-preview")
    public ApiResponse<?> preview(@PathVariable long id, @RequestBody Dates input) {
        return ApiResponse.ok(service.preview(id, input));
    }

    @PostMapping("/bookings/{id}/change-request")
    public ApiResponse<?> request(@PathVariable long id, @RequestBody Dates input) {
        return ApiResponse.ok(service.request(id, input));
    }

    @GetMapping("/bookings/{id}/change-requests")
    public ApiResponse<?> requests(@PathVariable long id) {
        return ApiResponse.ok(service.requests(id));
    }

    @GetMapping("/bookings/{id}/invoice")
    public ApiResponse<?> invoice(@PathVariable long id) {
        return ApiResponse.ok(invoices.customerInvoice(id));
    }

    @GetMapping("/bookings/{id}/invoice/pdf")
    public ResponseEntity<byte[]> pdf(@PathVariable long id) {
        var pdf = invoices.downloadCustomerInvoice(id);
        return ResponseEntity.ok()
                .contentType(MediaType.APPLICATION_PDF)
                .cacheControl(CacheControl.noStore())
                .headers(
                        headers ->
                                headers.setContentDisposition(
                                        ContentDisposition.attachment()
                                                .filename(pdf.name())
                                                .build()))
                .body(pdf.data());
    }

    @PostMapping("/bookings/{id}/reviews")
    @ResponseStatus(HttpStatus.CREATED)
    public ApiResponse<?> review(@PathVariable long id, @RequestBody ReviewInput input) {
        return ApiResponse.ok(service.review(id, input));
    }

    @GetMapping("/users/myReviews")
    public ApiResponse<?> reviews(
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return ApiResponse.ok(service.reviews(page, size));
    }

    @PostMapping("/bookings/{id}/rebook-preview")
    public ApiResponse<?> rebookQuote(@PathVariable long id, @RequestBody Rebook input) {
        return ApiResponse.ok(online.rebookQuote(id, input));
    }

    @PostMapping("/bookings/{id}/rebook")
    public ApiResponse<?> rebook(@PathVariable long id, @RequestBody Rebook input) {
        return ApiResponse.ok(online.rebook(id, input));
    }
}
