export function attachTrackingAlerts(page, browser = window) {
    const button = page.querySelector("[data-tracking-alert]");
    const announcement = page.querySelector("[data-tracking-update]");
    const AudioContext = browser.AudioContext || browser.webkitAudioContext;
    const navigator = browser.navigator;
    const canVibrate = typeof navigator?.vibrate === "function";
    const status = () => page.querySelector("[data-tracking-state]");
    const label = () => page.querySelector("[data-tracking-label]").textContent;
    let lastCall = status().dataset.trackingCall;
    let lastLabel = label();
    let enabled = false;
    let context;

    button.hidden = !AudioContext && !canVibrate;
    button.addEventListener("click", () => {
        enabled = !enabled;
        button.setAttribute("aria-pressed", String(enabled));
        if (!enabled || !AudioContext) return;
        try {
            context ||= new AudioContext();
            context.resume().catch(() => {});
        } catch {
            // Vibration and visual tracking still work on devices without usable audio.
        }
    });

    page.addEventListener("dineflex:tracking-sync", () => {
        const text = label();
        if (text !== lastLabel) {
            announcement.textContent = text;
            lastLabel = text;
        }
        const {trackingState, trackingCall} = status().dataset;
        if (trackingState !== "CALLED" || !trackingCall || trackingCall === lastCall) return;
        lastCall = trackingCall;
        if (!enabled) return;
        if (canVibrate) navigator.vibrate([180, 90, 180]);
        if (context?.state !== "running") return;
        const tone = context.createOscillator();
        const gain = context.createGain();
        const now = context.currentTime;
        tone.frequency.setValueAtTime(620, now);
        tone.frequency.setValueAtTime(820, now + 0.1);
        gain.gain.setValueAtTime(0.16, now);
        gain.gain.linearRampToValueAtTime(0, now + 0.35);
        tone.connect(gain);
        gain.connect(context.destination);
        tone.onended = () => {
            tone.disconnect();
            gain.disconnect();
        };
        tone.start(now);
        tone.stop(now + 0.35);
    });
}

if (typeof document !== "undefined") {
    const page = document.querySelector(".tracking");
    if (page) attachTrackingAlerts(page);
}
