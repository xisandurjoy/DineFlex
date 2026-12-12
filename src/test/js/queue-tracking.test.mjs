import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { runInNewContext } from 'node:vm';
import { attachTrackingAlerts } from '../../main/resources/static/assets/queue-tracking.js';

const tick = () => new Promise(resolve => setImmediate(resolve));

test('alerts are opt-in and sound and vibration occur once for each new call', () => {
    const result = [];
    const controls = {
        alert: Object.assign(new EventTarget(), {setAttribute(key, value) { this[key] = value; }}),
        update: {},
        state: {dataset: {trackingState: 'WAITING'}},
        label: {textContent: 'Waiting'}
    };
    const page = Object.assign(new EventTarget(), {
        querySelector: selector => controls[selector.slice(15, -1)]
    });
    class Audio {
        state = 'running';
        resume() { return Promise.resolve(); }
        createOscillator() {
            return {frequency: {setValueAtTime() {}}, connect() {}, start() { result.push('tone'); }, stop() {}};
        }
        createGain() {
            return {gain: {setValueAtTime() {}, linearRampToValueAtTime() {}}, connect() {}};
        }
    }
    attachTrackingAlerts(page, {AudioContext: Audio, navigator: {vibrate() { result.push('vibration'); }}});
    const sync = (trackingState, label, trackingCall) => {
        controls.state.dataset = {trackingState, trackingCall};
        controls.label.textContent = label;
        page.dispatchEvent(new Event('dineflex:tracking-sync'));
    };
    const toggle = () => controls.alert.dispatchEvent(new Event('click'));

    sync('WAITING', 'Get Ready');
    assert.equal(controls.update.textContent, 'Get Ready');
    sync('CALLED', 'Your Turn', '12:00');
    toggle();
    sync('CALLED', 'Your Turn', '12:00');
    assert.deepEqual(result, []);
    sync('CALLED', 'Your Turn', '12:01');
    sync('CALLED', 'Your Turn', '12:01');
    assert.deepEqual(result, ['vibration', 'tone']);
    toggle();
    sync('CALLED', 'Your Turn', '12:02');
    sync('COMPLETED', 'Completed');
    assert.deepEqual(result, ['vibration', 'tone']);
    assert.equal(controls.update.textContent, 'Completed');
});

test('tracking polls after losing the socket and reconnects automatically', async () => {
    const connection = {textContent: 'Connecting', dataset: {
        live: 'Live', polling: 'Polling', reconnecting: 'Reconnecting', offline: 'Unavailable'
    }};
    const page = Object.assign(new EventTarget(), {
        dataset: {live: '/live?view=queue'},
        querySelector() { return connection; }
    });
    let sockets = [];
    let retry;
    let poll;
    let available = true;
    let syncs = 0;
    page.addEventListener('dineflex:tracking-sync', () => syncs++);
    class WebSocket extends EventTarget {
        constructor() { super(); sockets.push(this); }
    }
    runInNewContext(readFileSync(new URL('../../main/resources/static/assets/app.js', import.meta.url), 'utf8'), {
        document: {
            addEventListener(type, callback) { if (type === 'DOMContentLoaded') callback(); },
            querySelector(selector) { return selector === '[data-live], [data-queue-refresh]' ? page : null; },
            querySelectorAll() { return []; }
        },
        window: Object.assign(new EventTarget(), {WebSocket}),
        location: {href: 'http://localhost/r/demo/track/private', protocol: 'http:'},
        WebSocket, Event, URL, AbortSignal,
        fetch: async () => {
            if (!available) throw new Error('disconnected');
            return {ok: true, text: async () => ''};
        },
        DOMParser: class { parseFromString() { return {querySelectorAll: () => [{}]}; } },
        setInterval(callback, delay) { if (delay === 8000) poll = callback; },
        setTimeout(callback) { retry = callback; }
    });
    sockets[0].dispatchEvent(new Event('open'));
    await tick();
    assert.equal(connection.textContent, 'Live');
    sockets[0].dispatchEvent(new Event('close'));
    assert.equal(connection.textContent, 'Reconnecting');
    available = false;
    poll();
    await tick();
    assert.equal(connection.textContent, 'Unavailable');
    available = true;
    poll();
    await tick();
    assert.equal(connection.textContent, 'Polling');
    retry();
    sockets[1].dispatchEvent(new Event('open'));
    await tick();
    assert.equal(connection.textContent, 'Live');
    assert.equal(syncs, 3);
});
