package com.dineflex.dineflex.controller;

import com.dineflex.dineflex.exception.Problem;
import com.dineflex.dineflex.model.QueueEntry;
import com.dineflex.dineflex.service.Queues;
import com.dineflex.dineflex.service.Tenants;
import com.dineflex.dineflex.service.Branding;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;

import java.time.Instant;


@Controller
public class PublicPages {
    private final Tenants tenants;
    private final Queues queues;
    private final Branding branding;

    public PublicPages(Tenants tenants, Queues queues, Branding branding) {
        this.tenants = tenants;
        this.queues = queues;
        this.branding = branding;
    }

    @ModelAttribute("localDemoAccess")
    boolean localDemoAccess(@RequestAttribute(name = "localDemoAccess", required = false) Boolean enabled) {
        return Boolean.TRUE.equals(enabled);
    }

    @ModelAttribute("onlineDemo")
    boolean onlineDemo(@RequestAttribute(name = "onlineDemo", required = false) Boolean enabled) {
        return Boolean.TRUE.equals(enabled);
    }

    @GetMapping("/")
    String landing() { return "serial/landing"; }

    @GetMapping("/login")
    String login() { return "login"; }

    @GetMapping("/r/{slug}/queue")
    String registration(@PathVariable String slug, Model model) {
        var restaurant = tenants.publicRestaurant(slug);
        model.addAttribute("restaurant", restaurant.displayName());
        model.addAttribute("hasLogo", branding.hasLogo(restaurant.id()));
        model.addAttribute("registration", queues.registrationStatus(restaurant, Instant.now()));
        return "queue-join";
    }

    @PostMapping("/r/{slug}/queue")
    String register(@PathVariable String slug, @RequestParam @NotBlank @Size(max = 100) String name,
                    @RequestParam @NotBlank @Size(max = 32) String phone, @RequestParam @Min(1) @Max(100) int guests) {
        var entry = queues.register(slug, name, phone, guests);
        return "redirect:/r/" + slug + "/track/" + entry.token();
    }

    @GetMapping("/r/{slug}/track/{token}")
    String tracking(@PathVariable String slug, @PathVariable String token, Model model) {
        model.addAttribute("entry", queues.queueTracking(slug, token));
        model.addAttribute("live", "/live?slug=" + slug + "&view=queue&key=" + token);
        return "serial/tracking";
    }

    @PostMapping("/r/{slug}/track/{token}")
    String action(@PathVariable String slug, @PathVariable String token, @RequestParam QueueEntry.Status action) {
        queues.customerAction(slug, token, action);
        return "redirect:/r/" + slug + "/track/" + token;
    }

    @GetMapping("/r/{slug}/tv")
    String tv(@PathVariable String slug, Model model, Authentication authentication) {
        model.addAttribute("hasLogo", branding.hasLogo(tenants.publicRestaurant(slug).id()));
        model.addAttribute("display", queues.display(slug));
        model.addAttribute("live", "/live?slug=" + slug + "&view=tv");
        model.addAttribute("staffBack", canOpenQueue(authentication));
        return "queue-tv";
    }

    private boolean canOpenQueue(Authentication authentication) {
        if (authentication == null || !authentication.isAuthenticated()) return false;
        try {
            tenants.queueStaff(Queues.OPERATORS);
            return true;
        } catch (Problem unavailable) {
            return false;
        }
    }

    @GetMapping("/api/public/{slug}/queue/{token}")
    @ResponseBody
    Queues.QueueTracking trackingData(@PathVariable String slug, @PathVariable String token) {
        return queues.queueTracking(slug, token);
    }

    @GetMapping("/api/public/{slug}/display")
    @ResponseBody
    Queues.Display displayData(@PathVariable String slug) { return queues.display(slug); }

    @GetMapping("/r/{slug}/logo")
    ResponseEntity<byte[]> logo(@PathVariable String slug) {
        return ResponseEntity.ok().cacheControl(CacheControl.noStore()).contentType(MediaType.IMAGE_PNG)
                .body(branding.logo(slug));
    }

}
