package com.example.hotelmanagement.web.admin.controller;

import com.example.hotelmanagement.modules.support.CustomerSupportService;
import com.example.hotelmanagement.modules.support.CustomerSupportService.*;

import lombok.RequiredArgsConstructor;

import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

@Controller
@RequiredArgsConstructor
@RequestMapping("/admin/receptionist/support")
@PreAuthorize("hasAuthority('support.manage')")
public class ReceptionSupportController {
    private final CustomerSupportService support;
    private final OperationsWeb web;

    @GetMapping
    public String queue(@RequestParam(defaultValue = "ACTIVE") Filter status,
            @RequestParam(defaultValue = "0") int page, Model model) {
        model.addAttribute("results", support.staffList(status, page));
        model.addAttribute("selectedStatus", status);
        return "admin/support/queue";
    }

    @GetMapping("/{id}")
    public String detail(@PathVariable long id, Model model) {
        model.addAttribute("detail", support.staffDetail(id));
        return "admin/support/detail";
    }

    @PostMapping("/{id}/messages")
    public String reply(@PathVariable long id, @RequestParam String body,
            @RequestParam(defaultValue = "false") boolean resolve, RedirectAttributes flash) {
        web.mutate(() -> support.staffReply(id, new Reply(body), resolve), flash);
        return "redirect:/admin/receptionist/support/" + id;
    }
}
