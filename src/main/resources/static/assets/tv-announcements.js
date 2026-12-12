const serialPattern = /^(?:[A-Z]-)?[0-9]{1,19}$/;
const serialKey = (serial, businessDay) => businessDay ? `${businessDay}:${serial}` : serial;

export function announcementQueue(saved = null) {
    let initialized = saved !== null;
    let revision = saved?.revision ?? 0;
    const calls = new Map(saved?.calls ?? []);
    let upcoming = [];
    let upcomingDue = saved?.upcomingDue ?? false;
    let lastUpcoming = saved?.lastUpcoming ?? "";

    function update(display) {
        const nextRevision = display.voiceRevision ?? 0;
        if (nextRevision !== revision || !display.voice.enabled) {
            calls.clear();
            upcomingDue = false;
            revision = nextRevision;
        }
        const active = new Set();
        for (const { serial, sequence, priorCalls = 0, businessDay } of display.calls) {
            if (typeof serial !== "string" || !serialPattern.test(serial) ||
                !Number.isSafeInteger(sequence) || sequence < 0) continue;
            const key = serialKey(serial, businessDay);
            active.add(key);
            const previous = calls.get(key);
            if (!previous || (previous.priorCalls ?? 0) !== priorCalls) {
                calls.set(key, {serial, sequence, priorCalls,
                    pending: initialized && display.voice.enabled
                        ? Math.max(revision === 0 && sequence === 0 ? 1 : 0, sequence - priorCalls) : 0,
                    count: 0, lastAt: null});
            } else if (sequence > previous.sequence) {
                if (display.voice.enabled) previous.pending += sequence - previous.sequence;
                previous.sequence = sequence;
            }
        }
        for (const serial of calls.keys()) {
            if (!active.has(serial)) calls.delete(serial);
        }
        upcoming = (display.upcomingNumbers ?? display.upcomingSerials.map(serial => ({serial})))
            .filter(({serial, businessDay}) => typeof serial === "string" && serialPattern.test(serial) &&
                !active.has(serialKey(serial, businessDay)));
        if (!active.size || !display.voice.upcoming) upcomingDue = false;
        initialized = true;
    }

    function next(voice, now) {
        if (!voice.enabled) return null;
        let repeat;
        for (const [key, call] of calls) {
            const serial = call.serial ?? key;
            if (call.pending > 0) return {key, serial, due: now, pending: true};
            if (call.lastAt === null || (!voice.untilResolved && call.count >= voice.count)) continue;
            const due = call.lastAt + voice.interval * 1000;
            if (!repeat || due < repeat.due) repeat = {key, serial, due, pending: false};
        }
        if (repeat?.due <= now) return repeat;
        const nextGroups = upcoming.slice(0, voice.upcomingCount);
        const upcomingKey = nextGroups.map(({serial, businessDay}) => serialKey(serial, businessDay)).join(",");
        if (voice.upcoming && upcomingDue && nextGroups.length && upcomingKey !== lastUpcoming) {
            return {serials: nextGroups.map(entry => entry.serial), upcomingKey, due: now};
        }
        return repeat ?? null;
    }

    function start(item, now) {
        if (item.serials) {
            lastUpcoming = item.upcomingKey ?? upcoming.filter(entry => item.serials.includes(entry.serial))
                .map(({serial, businessDay}) => serialKey(serial, businessDay)).join(",");
            upcomingDue = false;
            return;
        }
        const call = calls.get(item.key);
        if (item.pending) call.pending--;
        call.count++;
        call.lastAt = now;
        upcomingDue = true;
    }

    return {
        update, next, start,
        includes: key => calls.has(key),
        includesSerial: serial => [...calls].some(([key, call]) => (call.serial ?? key) === serial),
        progress: () => ({calls: [...calls], upcomingDue, lastUpcoming, revision})
    };
}
