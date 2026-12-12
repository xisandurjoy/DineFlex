package com.dineflex.dineflex.controller;

import com.dineflex.dineflex.enums.Role;
import com.dineflex.dineflex.model.QueueEntry;
import com.dineflex.dineflex.model.QueuePolicy;
import com.dineflex.dineflex.model.Restaurant;
import com.dineflex.dineflex.security.CurrentStaff;
import com.dineflex.dineflex.service.Queues;
import com.dineflex.dineflex.service.Tenants;
import com.dineflex.dineflex.utility.QrCodes;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.stereotype.Controller;
import org.springframework.ui.Model;
import org.springframework.web.bind.annotation.*;
import org.springframework.web.servlet.mvc.support.RedirectAttributes;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Locale;

@Controller
@RequestMapping("/ops")
public class QueueWorkspace {
    private final Queues queues;
    private final Tenants tenants;
    private final CurrentStaff staff;
    private final QrCodes qr;

    public QueueWorkspace(Queues queues, Tenants tenants, CurrentStaff staff, QrCodes qr) {
        this.queues = queues;
        this.tenants = tenants;
        this.staff = staff;
        this.qr = qr;
    }

    @ModelAttribute("restaurant")
    com.dineflex.dineflex.model.Restaurant restaurant() {
        return tenants.queueStaff(Queues.OPERATORS);
    }

    @ModelAttribute("localDemoAccess")
    boolean localDemoAccess(@RequestAttribute(name = "localDemoAccess", required = false) Boolean localDemo) {
        return Boolean.TRUE.equals(localDemo);
    }

    @ModelAttribute("onlineDemo")
    boolean onlineDemo(@RequestAttribute(name = "onlineDemo", required = false) Boolean enabled) {
        return Boolean.TRUE.equals(enabled);
    }

    @GetMapping
    String home() {
        return "redirect:/ops/queue";
    }

    @GetMapping("/queue")
    String queue(@RequestParam(defaultValue = "ALL") Queues.GroupSize groupSize, Model model) {
        populate(false, "", groupSize, model);
        model.addAttribute("groupSize", groupSize);
        model.addAttribute("groupSizes", Queues.GroupSize.values());
        return "serial/queue";
    }

    @GetMapping("/history")
    String history(@RequestParam(defaultValue = "") @Size(max = 100) String search, Model model) {
        populate(true, search, Queues.GroupSize.ALL, model);
        model.addAttribute("search", search);
        return "serial/history";
    }

    @PostMapping("/queue")
    String walkIn(@RequestParam @NotBlank @Size(max = 100) String name, @RequestParam @NotBlank @Size(max = 32) String phone,
                  @RequestParam @Min(1) @Max(100) int guests, RedirectAttributes flash) {
        var registration = queues.walkIn(name, phone, guests);
        var restaurant = restaurant();
        flash.addFlashAttribute("serial", registration.serial());
        flash.addFlashAttribute("privateLink", "/r/" + restaurant.slug() + "/track/" + registration.token());
        return "redirect:/ops/queue";
    }

    @PostMapping("/queue/next")
    String call() {
        queues.callNext();
        return "redirect:/ops/queue";
    }

    @PostMapping("/queue/pause")
    String pause(@RequestParam boolean paused) {
        queues.pause(paused);
        return "redirect:/ops/queue";
    }

    @PostMapping("/queue/override")
    String override(@RequestParam boolean enabled) {
        queues.queueOverride(enabled);
        return "redirect:/ops/queue";
    }

    @PostMapping("/queue/call-selected")
    String callSelected(@RequestParam(name = "ids", required = false) List<String> ids) {
        queues.callSelected(ids);
        return "redirect:/ops/queue";
    }

    @PostMapping("/queue/announce")
    String announce(@RequestParam Queues.VoiceAction action) {
        queues.announceQueue(action);
        return "redirect:/ops/queue";
    }

    @PostMapping("/queue/voice")
    String voiceEnabled(@RequestParam boolean enabled) {
        queues.voiceEnabled(enabled);
        return "redirect:/ops/queue";
    }

    @PostMapping("/queue/{id}/action")
    String action(@PathVariable String id, @RequestParam Action action, @RequestParam(required = false) Long version) {
        switch (action) {
            case CALL -> queues.callSelected(List.of(id));
            case RECALL -> queues.recall(id, version);
            case COMPLETE_AND_NEXT -> queues.completeAndCallNext(id);
            case COMPLETE -> queues.staffAction(id, QueueEntry.Status.COMPLETED, "");
            case SKIP -> queues.staffAction(id, QueueEntry.Status.SKIPPED, "");
            case CANCEL -> queues.staffAction(id, QueueEntry.Status.CANCELLED, "");
            case RESTORE -> queues.restore(id, version);
        }
        return "redirect:/ops/queue";
    }

    @GetMapping("/qr")
    String codes(Model model) {
        model.addAttribute("joinUrl", qr.url(registrationPath()));
        return "serial/qr";
    }

    @GetMapping("/qr/queue.png")
    ResponseEntity<byte[]> code(@RequestParam(defaultValue = "false") boolean download) {
        var response = ResponseEntity.ok().contentType(MediaType.IMAGE_PNG);
        if (download) response.header(HttpHeaders.CONTENT_DISPOSITION, "attachment; filename=dineflex-queue.png");
        return response.body(qr.png(registrationPath()));
    }

    @GetMapping("/tv")
    String tv() { return "redirect:/r/" + restaurant().slug() + "/tv"; }

    @GetMapping("/settings")
    String settings(Model model) {
        var role = staff.require(Queues.OPERATORS).role();
        model.addAttribute("canEdit", role == Role.OWNER || role == Role.MANAGER);
        model.addAttribute("voiceIntervals", Restaurant.VoiceSettings.INTERVALS);
        return "serial/settings";
    }

    @PostMapping(value = "/settings", params = "!section")
    String settings(@RequestParam @NotBlank @Size(max = 100) String name,
                    @RequestParam(defaultValue = "") @Size(max = 400) String description,
                    @RequestParam(defaultValue = "") @Size(max = 80) String contact,
                    @RequestParam(required = false) @Min(0) @Max(3600) Integer graceSeconds) {
        queues.settings(name, description, contact, graceSeconds);
        return "redirect:/ops/settings?saved";
    }

    @PostMapping(value = "/settings", params = {"section=voice", "!reset"})
    String voiceSettings(@RequestParam(defaultValue = "false") boolean enabled,
                         @RequestParam @Pattern(regexp = "bn|en") String language,
                         @RequestParam @Min(1) @Max(5) int count,
                         @RequestParam(defaultValue = "false") boolean untilResolved,
                         @RequestParam int interval,
                         @RequestParam(defaultValue = "false") boolean upcoming,
                         @RequestParam @Min(1) @Max(5) int upcomingCount,
                         @RequestParam @Min(0) @Max(100) int volume,
                         @RequestParam @Min(70) @Max(120) int speed,
                         @RequestParam(defaultValue = "false") boolean chime) {
        queues.voiceSettings(new Restaurant.VoiceSettings(enabled, language, count, untilResolved, interval,
                upcoming, upcomingCount, volume, speed, chime));
        return "redirect:/ops/settings?saved";
    }

    @PostMapping(value = "/settings", params = "section=daily")
    String queuePolicy(@RequestParam @Pattern(regexp = "([01][0-9]|2[0-3]):[0-5][0-9]") String resetTime,
                       @RequestParam(defaultValue = "") @Pattern(regexp = "([01][0-9]|2[0-3]):[0-5][0-9]|") String opensAt,
                       @RequestParam(defaultValue = "") @Pattern(regexp = "([01][0-9]|2[0-3]):[0-5][0-9]|") String closesAt,
                       @RequestParam(required = false) @Min(1) Integer capacity) {
        queues.queuePolicy(new QueuePolicy(resetTime, opensAt, closesAt, capacity));
        return "redirect:/ops/settings?saved";
    }

    @PostMapping(value = "/settings", params = {"section=voice", "reset"})
    String resetVoiceSettings() {
        queues.voiceSettings(Restaurant.VoiceSettings.defaults());
        return "redirect:/ops/settings?saved";
    }

    private String registrationPath() { return "/r/" + restaurant().slug() + "/queue"; }

    private void populate(boolean history, String search, Queues.GroupSize groupSize, Model model) {
        var workspace = groupSize == Queues.GroupSize.ALL ? queues.workspace(history) : queues.workspace(history, groupSize);
        var keyword = search.strip().toLowerCase(Locale.ROOT);
        var clock = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
                .withZone(ZoneId.of(workspace.restaurant().settings().zone()));
        int grace = workspace.restaurant().settings().graceSeconds();
        boolean onlineDemo = Boolean.TRUE.equals(model.asMap().get("onlineDemo"));
        var rows = history ? workspace.completed() : workspace.entries();
        model.addAttribute("entries", rows.stream()
                .map(entry -> Serial.from(entry, clock, grace, onlineDemo))
                .filter(entry -> keyword.isEmpty() || entry.name().toLowerCase(Locale.ROOT).contains(keyword)
                        || entry.phone().contains(keyword) || Long.toString(entry.serial()).contains(keyword))
                .toList());
        model.addAttribute("called", workspace.called().stream().map(entry -> Serial.from(entry, clock, grace, onlineDemo)).toList());
        model.addAttribute("completed", history ? List.of()
                : workspace.completed().stream().map(entry -> Serial.from(entry, clock, grace, onlineDemo)).toList());
        model.addAttribute("waiting", workspace.waiting());
        model.addAttribute("paused", workspace.restaurant().settings().queuePaused());
        var now = Instant.now();
        model.addAttribute("registration", Queues.registrationStatus(workspace.restaurant().settings(), now, workspace.waiting()));
        model.addAttribute("businessDay", workspace.restaurant().settings().queuePolicy().businessDay(now));
        model.addAttribute("live", "/live?view=staff");
    }

    public enum Action { CALL, RECALL, COMPLETE, COMPLETE_AND_NEXT, SKIP, CANCEL, RESTORE }

    public record Serial(String id, long serial, String name, String phone, int guests, QueueEntry.Status status,
                         String changedAt, String calledAt, Instant callDeadline, Instant waitingSince, Long version,
                         String businessDay) {
        static Serial from(QueueEntry entry, DateTimeFormatter clock, int graceSeconds, boolean onlineDemo) {
            var last = entry.history().isEmpty() ? entry.createdAt() : entry.history().get(entry.history().size() - 1).at();
            return new Serial(entry.id(), entry.serial(), onlineDemo ? Queues.demoGroupName(entry.serial()) : entry.name(),
                    onlineDemo ? Queues.demoContactCode(entry.phone()) : entry.phone(), entry.guests(),
                    Queues.queueStatus(entry.status()), clock.format(last),
                    entry.calledAt() == null ? null : clock.format(entry.calledAt()), entry.callDeadline(graceSeconds),
                    entry.waitingSince(), entry.version(), entry.businessDay());
        }
    }
}
