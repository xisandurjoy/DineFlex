import { announcementQueue } from "./tv-announcements.js";

const bengaliDigits = serial => serial.replace(/[0-9]/g, digit => "০১২৩৪৫৬৭৮৯"[digit]);
const speechText = {
    en: serial => serial === null ? "Speaker test." :
        "Serial number " + serial.replace("-", " ") + ", please proceed to the reception.",
    bn: serial => serial === null ? "বাংলা স্পিকার পরীক্ষা।" :
        "সিরিয়াল নম্বর " + serial.replace("-", " ").replace(/[A-Z]/g, letter => banglaLetters[letter.charCodeAt(0) - 65])
            .replace(/[0-9]/g, digit => "০১২৩৪৫৬৭৮৯"[digit]) + ", অনুগ্রহ করে রিসেপশনে আসুন।"
};
const banglaLetters = "এ বি সি ডি ই এফ জি এইচ আই জে কে এল এম এন ও পি কিউ আর এস টি ইউ ভি ডাবলিউ এক্স ওয়াই জেড".split(" ");

function groupText(serials, language, called) {
    const list = new Intl.ListFormat(language).format(language === "bn" ? serials.map(bengaliDigits) : serials);
    if (called) return language === "bn" ? "সিরিয়াল নম্বর " + list + "। অনুগ্রহ করে রিসেপশনে আসুন।"
        : "Serial numbers " + list + ". Please proceed to the reception.";
    return language === "bn" ? "পরবর্তী সিরিয়াল " + list + "। অনুগ্রহ করে প্রস্তুত থাকুন।"
        : "Upcoming serial numbers " + list + ". Please be ready.";
}

export function attachBackNavigation(link, page = document) {
    link.addEventListener("click", async event => {
        if (event.defaultPrevented || event.button !== 0 || event.altKey || event.ctrlKey || event.metaKey || event.shiftKey) return;
        if (!page.fullscreenElement && !page.webkitFullscreenElement) return;
        event.preventDefault();
        try {
            const exit = page.exitFullscreen || page.webkitExitFullscreen;
            await exit?.call(page);
        } catch {
            // Navigation still works if the browser rejects exiting fullscreen.
        }
        page.location.assign(link.href);
    });
}

function clipNames(serial) {
    if (serial === null) return ["test"];
    const [prefix, digits] = serial.includes("-") ? serial.split("-") : [null, serial];
    const number = /^(?:0|[1-9][0-9]?)$/.test(digits) ? [digits] : [...digits];
    return ["start", ...(prefix ? [prefix] : []), ...number, "end"];
}

function approvedNumberClips(serial) {
    const numbers = /^(?:0|[1-9][0-9]?)$/.test(serial) ? [serial] : [...serial];
    return numbers.map(number => "bn-number-" + number.padStart(3, "0"));
}

function speechGain(buffer) {
    const samples = buffer.getChannelData(0);
    const frame = Math.max(1, Math.round(buffer.sampleRate / 100));
    let peak = 0;
    let speechPower = 0;
    let speechSamples = 0;
    for (let start = 0; start < samples.length; start += frame) {
        const end = Math.min(start + frame, samples.length);
        let power = 0;
        for (let i = start; i < end; i++) {
            power += samples[i] ** 2;
            peak = Math.max(peak, Math.abs(samples[i]));
        }
        if (power / (end - start) > 10 ** (-42 / 10)) {
            speechPower += power;
            speechSamples += end - start;
        }
    }
    return speechSamples ? Math.min(Math.sqrt(10 ** (-21 / 10) * speechSamples / speechPower), 0.8 / peak) : 1;
}

export function attachVoiceControls(root, browser = window) {
    const enable = root.querySelector("[data-enable]");
    const mute = root.querySelector("[data-mute]");
    const volume = root.querySelector("[data-volume]");
    const language = root.querySelector("[data-language]");
    const speed = root.querySelector("[data-speed]");
    const chimeToggle = root.querySelector("[data-chime]");
    const tests = [...root.querySelectorAll("[data-test]")];
    const status = root.querySelector("[data-audio-status]");
    const banglaStatus = root.querySelector("[data-bangla-status]");
    const synthesis = browser.speechSynthesis;
    const Utterance = browser.SpeechSynthesisUtterance;
    const Audio = browser.AudioContext || browser.webkitAudioContext;
    const speechAvailable = Boolean(synthesis && Utterance);
    const canPlayClips = Boolean(Audio && browser.fetch);
    const preview = !root.dataset.displayUrl;
    const storageKey = "dineflex.tv.progress:" + root.dataset.restaurant;
    const pending = [];
    const manualEvents = new Set();
    let waitingSerials = [];
    let saved = null;
    try {
        if (!preview) saved = JSON.parse(browser.sessionStorage.getItem(storageKey) || "null");
    } catch {
        // Progress remains usable in the current page when storage is blocked.
    }
    const queue = preview ? null : announcementQueue(saved);
    let voiceSettings;
    let voiceRevision = 0;
    let voiceAllowed = false;
    let fetching;
    let refreshAgain = false;
    let snapshotReady = false;
    let wake;
    let activeItem;

    let context;
    let audioReady;
    let clips;
    const approvedClips = new Map();
    let approvedFailed = false;
    let englishTestClip;
    let banglaNextClip;
    let enabled = false;
    let muted = false;
    let playing = false;
    let active;
    let audioFailed = false;
    let banglaVoiceFailed = false;
    let banglaClipsFailed = false;
    let englishVoiceFailed = false;
    let upcomingFailed = false;
    let voices = [];
    const chooseVoice = tag => {
        const matches = voices.filter(voice => voice.lang.toLowerCase().split(/[-_]/)[0] === tag);
        const locale = voice => voice.lang.toLowerCase().replaceAll("_", "-");
        if (tag === "bn") {
            return matches.find(voice => locale(voice) === "bn-bd") ||
                matches.find(voice => locale(voice) === "bn-in") || matches[0];
        }
        return matches.find(voice => voice.localService) || matches[0];
    };

    function render() {
        const supported = speechAvailable || Audio;
        if (enable) enable.disabled = enabled || !supported;
        if (mute) {
            mute.disabled = !enabled;
            mute.setAttribute("aria-pressed", String(muted));
            mute.textContent = muted ? mute.dataset.unmute : mute.dataset.mute;
        }
        for (const test of tests) test.disabled = !supported || !preview && (!enabled || !voiceAllowed) ||
            muted || Number(volume.value) === 0;

        const english = language.value === "en";
        const state = voiceSettings?.enabled === false ? "off"
            : !speechAvailable && (!Audio || audioFailed) ? "unavailable"
            : !enabled ? "enable"
            : muted || Number(volume.value) === 0 ? "muted"
            : englishVoiceFailed ? "speechError"
            : english && !chooseVoice("en") ? (Audio && !audioFailed ? "chimeOnly" : "unavailable")
            : !Audio || audioFailed ? "noChime" : "ready";
        status.textContent = status.dataset[state];

        const warning = banglaClipsFailed ? "speechError"
            : upcomingFailed && !english ? "upcoming"
            : root.dataset.approvedBanglaAudio && canPlayClips && !audioFailed && !approvedFailed ? ""
            : chooseVoice("bn") && !banglaVoiceFailed ? ""
            : canPlayClips && !audioFailed ? "fallback" : "unavailable";
        banglaStatus.hidden = !warning;
        banglaStatus.textContent = warning ? banglaStatus.dataset[warning] : "";
    }

    function loadVoices() {
        voices = speechAvailable ? synthesis.getVoices() : [];
        render();
    }

    function stop() {
        pending.length = 0;
        active?.abort();
    }

    function stopAnnouncements() {
        voiceAllowed = false;
        browser.clearTimeout(wake);
        stop();
    }

    function speak(text, voice, signal) {
        return new Promise(resolve => {
            const utterance = new Utterance(text);
            utterance.voice = voice;
            utterance.lang = voice.lang;
            utterance.volume = Number(volume.value) / 100;
            utterance.rate = playbackRate();
            function finish(success) {
                clearTimeout(timeout);
                signal.removeEventListener("abort", abort);
                utterance.onend = utterance.onerror = null;
                resolve(success);
            }
            function abort() {
                finish(false);
                synthesis.cancel();
            }
            const timeout = setTimeout(abort, 20000);
            signal.addEventListener("abort", abort, { once: true });
            utterance.onend = () => finish(true);
            utterance.onerror = () => finish(false);
            try {
                synthesis.speak(utterance);
            } catch {
                finish(false);
            }
        });
    }

    async function fetchAsset(path) {
        const response = await browser.fetch(path, { signal: AbortSignal.timeout?.(10000) });
        if (!response.ok) throw new Error("Voice asset unavailable");
        return response;
    }

    async function decodeClip(path) {
        const response = await fetchAsset(path);
        return context.decodeAudioData(await response.arrayBuffer());
    }

    async function loadClips() {
        if (!clips) {
            const wav = root.dataset.banglaAudio;
            clips = Promise.all([
                decodeClip(wav),
                fetchAsset(wav.replace(/\.wav$/, ".json")).then(response => response.json())
            ]).catch(error => {
                clips = null;
                throw error;
            });
        }
        return clips;
    }

    function playbackRate() {
        return Math.min(120, Math.max(70, Number(speed?.value || voiceSettings?.speed || 90))) / 100;
    }

    function playClip(buffer, [offset, duration], signal, level = 1) {
        return new Promise((resolve, reject) => {
            const source = context.createBufferSource();
            const gain = context.createGain();
            source.buffer = buffer;
            const rate = playbackRate();
            if (source.playbackRate) source.playbackRate.value = rate;
            gain.gain.setValueAtTime(Number(volume.value) / 100 * level, context.currentTime);
            source.connect(gain);
            gain.connect(context.destination);
            function finish(error) {
                clearTimeout(timeout);
                signal.removeEventListener("abort", abort);
                source.onended = null;
                source.disconnect();
                gain.disconnect();
                if (error) reject(error);
                else resolve();
            }
            function abort() {
                finish();
                source.stop();
            }
            const timeout = setTimeout(() => {
                finish(new Error("Voice playback timed out"));
                source.stop();
            }, duration * 1000 / rate + 2000);
            source.onended = () => finish();
            signal.addEventListener("abort", abort, { once: true });
            try {
                source.start(0, offset, duration);
            } catch (error) {
                finish(error);
            }
        });
    }

    async function playRecordedBangla(names, signal, next = false) {
        if (!canPlayClips || context?.state !== "running") return false;
        const [buffer, indexes] = await loadClips();
        if (next && !signal.aborted) {
            banglaNextClip ||= await decodeClip(root.dataset.banglaNextAudio);
            if (!signal.aborted) await playClip(banglaNextClip, [0, banglaNextClip.duration], signal);
        }
        for (const name of names) {
            if (signal.aborted) return false;
            await playClip(buffer, indexes[name], signal);
        }
        return !signal.aborted;
    }

    async function playApprovedBangla(serial, serials, calledGroup, signal) {
        const directory = root.dataset.approvedBanglaAudio;
        if (!directory || !canPlayClips || context?.state !== "running") return false;
        const values = serials ?? [serial ?? "15"];
        if (!values.every(value => /^\d+$/.test(value))) return false;
        const upcoming = serials && !calledGroup;
        const names = upcoming ? ["bn-upcoming-start"] : ["bn-called-start"];
        values.forEach((value, index) => {
            if (index > 0 && index === values.length - 1) names.push("bn-and");
            names.push(...approvedNumberClips(value));
        });
        names.push(upcoming ? "bn-upcoming-end" : "bn-called-end");

        let ready;
        try {
            ready = await Promise.all(names.map(name => {
                if (!approvedClips.has(name)) {
                    approvedClips.set(name, decodeClip(directory + name + ".mp3")
                        .then(buffer => ({buffer, level: speechGain(buffer)}))
                        .catch(error => {
                            approvedClips.delete(name);
                            throw error;
                        }));
                }
                return approvedClips.get(name);
            }));
        } catch {
            approvedFailed = true;
            return false;
        }
        for (const {buffer, level} of ready) {
            if (signal.aborted) break;
            await playClip(buffer, [0, buffer.duration], signal, level);
        }
        if (!signal.aborted) {
            approvedFailed = false;
            banglaClipsFailed = false;
            upcomingFailed = false;
            render();
        }
        return true;
    }

    async function announce({ serial, serials, calledGroup, choice }, signal) {
        if (signal.aborted) return;
        if (choice === "bn" && await playApprovedBangla(serial, serials, calledGroup, signal)) return;
        if (signal.aborted) return;
        if (serials) {
            const voice = chooseVoice(choice);
            let spoken = voice && await speak(groupText(serials, choice, calledGroup), voice, signal);
            if (!spoken && choice === "bn" && !signal.aborted) {
                try {
                    const numbers = serials.flatMap(value => clipNames(value).slice(1, -1));
                    spoken = calledGroup
                        ? await playRecordedBangla(["start", ...numbers, "end"], signal)
                        : await playRecordedBangla(["start", ...numbers], signal, true);
                } catch {
                    if (!calledGroup) banglaNextClip = null;
                }
            }
            if (!signal.aborted) {
                if (choice === "en") englishVoiceFailed = !spoken;
                else if (calledGroup) banglaClipsFailed = !spoken;
                else upcomingFailed = !spoken;
                render();
            }
            return;
        }
        if (choice === "en" && serial === null && canPlayClips && context?.state === "running") {
            try {
                englishTestClip ||= await decodeClip(root.dataset.englishTestAudio);
                if (signal.aborted) return;
                await playClip(englishTestClip, [0, englishTestClip.duration], signal);
                if (!signal.aborted) {
                    englishVoiceFailed = false;
                    render();
                }
                return;
            } catch {
                englishTestClip = null;
                if (signal.aborted) return;
            }
        }
        const voice = chooseVoice(choice);
        const spoken = voice && await speak(speechText[choice](serial), voice, signal);
        if (signal.aborted) return;
        if (choice === "en") {
            englishVoiceFailed = !spoken;
        } else {
            banglaVoiceFailed = Boolean(voice && !spoken);
            if (!spoken && canPlayClips && !audioFailed) {
                try {
                    const played = await playRecordedBangla(clipNames(serial), signal);
                    if (!signal.aborted) banglaClipsFailed = !played;
                } catch {
                    if (!signal.aborted) banglaClipsFailed = true;
                }
            } else if (spoken) {
                banglaClipsFailed = false;
            }
        }
        render();
    }

    function chime(signal) {
        if (context?.state !== "running" || signal.aborted) return Promise.resolve();
        return new Promise(resolve => {
            const oscillator = context.createOscillator();
            const gain = context.createGain();
            const now = context.currentTime;
            oscillator.frequency.setValueAtTime(620, now);
            oscillator.frequency.setValueAtTime(830, now + 0.10);
            gain.gain.setValueAtTime(Number(volume.value) / 500, now);
            gain.gain.linearRampToValueAtTime(0, now + 0.22);
            oscillator.connect(gain);
            gain.connect(context.destination);
            function finish() {
                clearTimeout(timeout);
                signal.removeEventListener("abort", finish);
                oscillator.onended = null;
                oscillator.disconnect();
                gain.disconnect();
                resolve();
            }
            const timeout = setTimeout(finish, 750);
            oscillator.onended = finish;
            signal.addEventListener("abort", finish, { once: true });
            oscillator.start(now);
            oscillator.stop(now + 0.23);
        });
    }

    function pendingUpcoming(requested) {
        return waitingSerials.slice(0, voiceSettings.upcomingCount).filter(serial => requested.includes(serial));
    }

    async function play() {
        if (playing) return;
        playing = true;
        try {
            while (canPlay()) {
                let item = pending.shift();
                if (item?.manual) {
                    if (!await synchronize() || !canPlay() || (item.manual.revision ?? 0) !== voiceRevision) continue;
                    const {called, upcoming} = item.manual;
                    const parts = [
                        {serials: called.filter(serial => queue.includesSerial(serial)), calledGroup: true},
                        {serials: pendingUpcoming(upcoming)}
                    ].filter(part => part.serials.length);
                    if (!parts.length) continue;
                    item = {parts, upcoming, choice: language.value};
                } else if (!item) {
                    const candidate = voiceSettings && queue.next(voiceSettings, Date.now());
                    if (!candidate || candidate.due > Date.now() || !await synchronize() || !canPlay()) break;
                    item = queue.next(voiceSettings, Date.now());
                    if (!item || item.due > Date.now()) break;
                    queue.start(item, Date.now());
                    saveProgress();
                    item.choice = language.value;
                    activeItem = item;
                }
                active = new AbortController();
                await audioReady;
                try {
                    if ((chimeToggle?.checked ?? voiceSettings?.chime ?? true) &&
                        (!item.serials || item.choice === "bn" || chooseVoice(item.choice))) await chime(active.signal);
                } catch {
                    audioFailed = true;
                    render();
                }
                try {
                    if (item.parts) {
                        for (const part of item.parts) {
                            if (active.signal.aborted) break;
                            if (!part.calledGroup && item.parts.length > 1) {
                                if (!await synchronize() || active.signal.aborted || !canPlay()) break;
                                part.serials = pendingUpcoming(item.upcoming);
                                if (!part.serials.length) break;
                            }
                            await announce({...part, choice: item.choice}, active.signal);
                            if (!part.calledGroup && !active.signal.aborted) {
                                queue.start(part, Date.now());
                                saveProgress();
                            }
                        }
                    } else await announce(item, active.signal);
                } catch {
                    if (item.choice === "bn") banglaClipsFailed = true;
                    else englishVoiceFailed = true;
                    render();
                }
                activeItem = null;
            }
        } finally {
            active = null;
            activeItem = null;
            playing = false;
            scheduleWake();
        }
    }

    function canPlay() {
        return (preview || voiceAllowed) && enabled && !muted && Number(volume.value) > 0;
    }

    function activate() {
        if (enabled) return;
        enabled = true;
        muted = false;
        if (Audio) {
            try {
                context ||= new Audio();
                audioReady = Promise.resolve(context.resume()).catch(() => { audioFailed = true; render(); });
            } catch {
                audioFailed = true;
            }
        }
        if (speechAvailable) synthesis.resume();
        loadVoices();
    }

    enable?.addEventListener("click", () => {
        activate();
        void refreshDisplay();
    });
    mute?.addEventListener("click", () => {
        muted = !muted;
        if (muted) stop();
        else void refreshDisplay();
        render();
    });
    volume.addEventListener("input", () => {
        if (Number(volume.value) === 0) stop();
        else if (!preview) void refreshDisplay();
        render();
    });
    language.addEventListener("change", () => {
        englishVoiceFailed = false;
        upcomingFailed = false;
        loadVoices();
    });
    for (const test of tests) {
        test.addEventListener("click", () => {
            if (preview) activate();
            if (!canPlay()) return;
            pending.push({ serial: null, choice: test.dataset.test });
            void play();
        });
    }
    if (speechAvailable) synthesis.addEventListener("voiceschanged", loadVoices);
    loadVoices();

    function saveProgress() {
        try {
            browser.sessionStorage.setItem(storageKey, JSON.stringify(queue.progress()));
        } catch {
            // Reconnects are still deduplicated within this page.
        }
    }

    function synchronize() {
        if (fetching) {
            refreshAgain = true;
            return fetching;
        }
        fetching = (async () => {
            let updated;
            do {
                refreshAgain = false;
                updated = false;
                try {
                    const response = await browser.fetch(root.dataset.displayUrl,
                        {cache: "no-store", signal: AbortSignal.timeout?.(6000)});
                    if (!response.ok) continue;
                    const display = await response.json();
                    const revision = display.voiceRevision ?? 0;
                    if (revision < voiceRevision) continue;
                    if (revision > voiceRevision || !display.voice.enabled) stopAnnouncements();
                    voiceRevision = revision;
                    const nextSettings = display.voice;
                    if (!voiceSettings || voiceSettings.language !== nextSettings.language) {
                        language.value = nextSettings.language;
                        upcomingFailed = false;
                        englishVoiceFailed = false;
                    }
                    if (!voiceSettings || voiceSettings.volume !== nextSettings.volume) {
                        volume.value = String(nextSettings.volume);
                    }
                    voiceSettings = nextSettings;
                    voiceAllowed = voiceSettings.enabled;
                    waitingSerials = display.upcomingSerials;
                    queue.update(display);
                    if (activeItem && (Number(volume.value) === 0 ||
                        (activeItem.key && !queue.includes(activeItem.key)))) active?.abort();
                    saveProgress();
                    render();
                    updated = true;
                } catch {
                    // A stale snapshot must not authorize audio playback.
                }
            } while (refreshAgain);
            snapshotReady = updated;
            return updated;
        })().finally(() => { fetching = null; });
        return fetching;
    }

    function scheduleWake() {
        if (!queue) return;
        browser.clearTimeout(wake);
        if (playing || !canPlay() || !snapshotReady || !voiceSettings) return;
        const now = Date.now();
        const next = queue.next(voiceSettings, now);
        if (next) {
            wake = browser.setTimeout(() => void refreshDisplay(), Math.max(1000, next.due - now));
        }
    }

    async function refreshDisplay() {
        if (!queue) return;
        if (await synchronize()) void play();
        scheduleWake();
    }

    if (queue) {
        const live = root.closest("[data-live]");
        live.addEventListener("dineflex:refresh", () => void refreshDisplay());
        live.addEventListener("dineflex:live", event => {
            let message;
            try {
                message = JSON.parse(event.detail);
            } catch {
                return;
            }
            if (message?.type === "queue-voice" && Number.isSafeInteger(message.revision) &&
                message.revision > voiceRevision && typeof message.enabled === "boolean") {
                voiceRevision = message.revision;
                stopAnnouncements();
                if (voiceSettings && !message.enabled) voiceSettings = {...voiceSettings, enabled: false};
                render();
                void refreshDisplay();
                return;
            }
            if (message?.type !== "queue-announce" || typeof message.id !== "string" ||
                manualEvents.has(message.id) || !Array.isArray(message.called) || !Array.isArray(message.upcoming)) return;
            manualEvents.add(message.id);
            if (manualEvents.size > 128) manualEvents.delete(manualEvents.values().next().value);
            if (!canPlay()) return;
            pending.push({manual: message});
            void play();
        });
        browser.setInterval(() => void refreshDisplay(), 8000);
        void refreshDisplay();
    }
}

if (typeof document !== "undefined") {
    const controls = document.querySelector("[data-tv-voice]");
    if (controls) attachVoiceControls(controls);
    const back = document.querySelector("[data-tv-back]");
    if (back) attachBackNavigation(back);
    const fullscreen = document.querySelector("[data-tv-fullscreen]");
    if (fullscreen && document.fullscreenEnabled && document.documentElement.requestFullscreen) {
        fullscreen.hidden = false;
        document.addEventListener("fullscreenchange", () => {
            fullscreen.textContent = document.fullscreenElement ? fullscreen.dataset.exit : fullscreen.dataset.enter;
        });
        fullscreen.addEventListener("click", async () => {
            try {
                if (document.fullscreenElement) await document.exitFullscreen();
                else await document.documentElement.requestFullscreen();
            } catch {
                // Browser fullscreen shortcuts remain available.
            }
        });
    }
}
