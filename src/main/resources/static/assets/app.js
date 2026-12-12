document.addEventListener("DOMContentLoaded", () => {
    window.lucide?.createIcons();
    document.querySelectorAll(".sidebar a").forEach(link => {
        if (link.pathname === location.pathname) link.setAttribute("aria-current", "page");
    });
    document.querySelectorAll("[data-print]").forEach(button => button.addEventListener("click", () => print()));
    const formatDuration = seconds => `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, "0")}`;
    const updateTimers = () => {
        const now = Date.now();
        document.querySelectorAll("time[data-deadline]").forEach(timer => {
            const remaining = Date.parse(timer.dateTime) - now;
            timer.textContent = formatDuration(Math.max(0, Math.ceil(remaining / 1000)));
            const overdue = timer.parentElement.querySelector("[data-overdue]");
            if (overdue) overdue.hidden = remaining > 0;
        });
        document.querySelectorAll("time[data-waiting-since]").forEach(timer => {
            const elapsed = now - Date.parse(timer.dateTime);
            timer.textContent = formatDuration(Math.max(0, Math.floor(elapsed / 1000)));
        });
    };
    updateTimers();
    if (document.querySelector("[data-live]")) setInterval(updateTimers, 1000);
    document.addEventListener("submit", async event => {
        const form = event.target;
        if (form.dataset.confirm && !window.confirm(form.dataset.confirm)) {
            event.preventDefault();
            return;
        }
        if (form.hasAttribute("data-submit-once")) {
            if (form.dataset.submitted || !event.submitter) event.preventDefault();
            else form.dataset.submitted = "true";
        }
    });
    const source = document.querySelector("[data-live], [data-queue-refresh]");
    if (source) {
        const connection = source.querySelector("[data-tracking-connection]");
        let trackingFailed = false;
        const connectionStatus = state => {
            if (connection && connection.textContent !== connection.dataset[state]) {
                connection.textContent = connection.dataset[state];
            }
        };
        const trackingUnavailable = () => {
            if (!connection) return;
            trackingFailed = true;
            connectionStatus("offline");
        };
        let active = false;
        let queued = false;
        let pending = false;
        let reconnect = 1000;
        let noticeTimer;
        const sync = async () => {
            if (pending) {
                if (connection) queued = true;
                return;
            }
            if (document.hidden && !connection) return;
            const regions = [...document.querySelectorAll("[data-live-region]")];
            if (!connection && regions.some(region => region.contains(document.activeElement) && document.activeElement !== document.body)) {
                queued = true;
                return;
            }
            pending = true;
            try {
                const response = await fetch(location.href, {
                    cache: "no-store", signal: connection ? AbortSignal.timeout?.(6000) : undefined
                });
                if (!response.ok || response.redirected) {
                    if (response.redirected || response.status === 403 || response.status === 404) location.reload();
                    trackingUnavailable();
                    return;
                }
                const view = new DOMParser().parseFromString(await response.text(), "text/html");
                const next = [...view.querySelectorAll("[data-live-region]")];
                if (connection && !next.length) {
                    trackingUnavailable();
                    return;
                }
                let changed = false;
                regions.forEach((region, index) => {
                    if (!next[index] || (region.dataset.trackingCall === next[index].dataset.trackingCall &&
                        summary(region) === summary(next[index]))) return;
                    const cancelFocused = connection && region.contains(document.activeElement);
                    const selected = new Set([...region.querySelectorAll("[data-queue-select]:checked")].map(input => input.value));
                    next[index].querySelectorAll("[data-queue-select]").forEach(input => { input.checked = selected.has(input.value); });
                    region.replaceWith(next[index]);
                    if (cancelFocused) next[index].querySelector("button[value='CANCELLED']")?.focus({preventScroll: true});
                    changed = true;
                });
                if (connection) {
                    trackingFailed = false;
                    connectionStatus(active ? "live" : "polling");
                    source.dispatchEvent(new Event("dineflex:tracking-sync"));
                }
                if (changed) {
                    updateTimers();
                    window.lucide?.createIcons();
                    const status = document.querySelector("[data-update-status]");
                    if (status) {
                        status.hidden = false;
                        clearTimeout(noticeTimer);
                        noticeTimer = setTimeout(() => { status.hidden = true; }, 3500);
                    }
                }
            } catch {
                trackingUnavailable();
            } finally {
                pending = false;
                if (connection && queued) {
                    queued = false;
                    void sync();
                }
            }
        };
        const connect = () => {
            const address = new URL(source.dataset.live, location.href);
            address.protocol = location.protocol === "https:" ? "wss:" : "ws:";
            const socket = new WebSocket(address);
            socket.addEventListener("open", () => {
                active = true;
                reconnect = 1000;
                sync();
                source.dispatchEvent(new Event("dineflex:refresh"));
            });
            socket.addEventListener("message", event => {
                if (event.data === "refresh") {
                    sync();
                    source.dispatchEvent(new Event("dineflex:refresh"));
                }
                else source.dispatchEvent(new CustomEvent("dineflex:live", { detail: event.data }));
            });
            socket.addEventListener("close", () => {
                active = false;
                if (!trackingFailed) connectionStatus("reconnecting");
                setTimeout(connect, reconnect);
                reconnect = Math.min(reconnect * 2, 30000);
            });
        };
        if (source.dataset.live && "WebSocket" in window) connect();
        else if (connection) sync();
        if (connection) {
            window.addEventListener("offline", trackingUnavailable);
            window.addEventListener("online", () => {
                connectionStatus("reconnecting");
                void sync();
            });
        }
        setInterval(() => { if (!active || queued || trackingFailed) { queued = false; sync(); } }, 8000);
        setInterval(sync, 60000);
        document.addEventListener("visibilitychange", () => { if (!document.hidden) sync(); });
    }

});

function summary(region) {
    const clone = region.cloneNode(true);
    clone.querySelectorAll("time[data-deadline], time[data-waiting-since]").forEach(timer => { timer.textContent = timer.dateTime; });
    return clone.textContent.trim();
}
