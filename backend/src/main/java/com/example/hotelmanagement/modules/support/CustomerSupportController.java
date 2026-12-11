package com.example.hotelmanagement.modules.support;

import com.example.hotelmanagement.common.api.ApiResponse;
import com.example.hotelmanagement.common.pagination.PageResponse;
import com.example.hotelmanagement.modules.support.CustomerSupportService.*;

import jakarta.validation.Valid;

import lombok.RequiredArgsConstructor;

import org.springframework.web.bind.annotation.*;

@RestController
@RequiredArgsConstructor
@RequestMapping("/api/v1/support/tickets")
public class CustomerSupportController {
    private final CustomerSupportService support;

    @PostMapping
    public ApiResponse<Detail> create(@Valid @RequestBody Create request) {
        return ApiResponse.ok(support.create(request));
    }

    @GetMapping
    public ApiResponse<PageResponse<Ticket>> list(
            @RequestParam(defaultValue = "ALL") Filter status,
            @RequestParam(defaultValue = "0") int page,
            @RequestParam(defaultValue = "10") int size) {
        return ApiResponse.ok(support.list(status, page, size));
    }

    @GetMapping("/{id}")
    public ApiResponse<Detail> detail(@PathVariable long id) {
        return ApiResponse.ok(support.detail(id));
    }

    @PostMapping("/{id}/messages")
    public ApiResponse<Message> reply(@PathVariable long id, @Valid @RequestBody Reply request) {
        return ApiResponse.ok(support.reply(id, request));
    }

    @PatchMapping("/{id}/close")
    public ApiResponse<Void> close(@PathVariable long id) {
        support.close(id);
        return ApiResponse.okMessage("Đã đóng yêu cầu hỗ trợ");
    }
}
