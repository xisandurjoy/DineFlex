import assert from 'node:assert/strict';
import { readFileSync } from 'node:fs';
import test from 'node:test';
import { attachBackNavigation, attachVoiceControls } from '../../main/resources/static/assets/tv-voice.js';
import { announcementQueue } from '../../main/resources/static/assets/tv-announcements.js';

const english = {lang: 'en-US', localService: true};
const bangla = {lang: 'bn-BD', localService: true};
const asset = new URL('../../main/resources/static/assets/audio/', import.meta.url);
const indexes = JSON.parse(readFileSync(new URL('tv-bn.json', asset), 'utf8'));
const namesByOffset = new Map(Object.entries(indexes).map(([name, [offset]]) => [offset, name]));
const tick = () => new Promise(resolve => setImmediate(resolve));
const policy = {enabled: true, language: 'en', count: 3, untilResolved: false, interval: 30,
    upcoming: false, upcomingCount: 2, volume: 80, speed: 90, chime: true};
const snapshot = (calls = [], upcomingSerials = [], voice = {}, voiceRevision = 0) => ({
    calls: calls.map(([serial, sequence, priorCalls]) => ({serial, sequence, priorCalls})),
    upcomingSerials, voice: {...policy, ...voice}, voiceRevision
});

function panel(voices = [english], data = new Map(), audioAvailable = true, assetsAvailable = true,
               display = snapshot(), approved = false) {
    const names = ['enable', 'mute', 'volume', 'language', 'test-bn', 'test-en', 'audio-status', 'bangla-status'];
    const controls = Object.fromEntries(names.map(name => [name, Object.assign(new EventTarget(), {
        dataset: {}, setAttribute(key, value) { this[key] = value; }
    })]));
    controls.mute.dataset = {mute: 'Mute', unmute: 'Unmute'};
    controls.volume.value = '80';
    controls.language.value = 'en';
    controls['test-bn'].dataset.test = 'bn';
    controls['test-en'].dataset.test = 'en';
    for (const name of ['audio-status', 'bangla-status']) {
        controls[name].dataset = Object.fromEntries(
        ['enable', 'ready', 'muted', 'fallback', 'chimeOnly', 'speechError', 'unavailable', 'noChime', 'upcoming', 'off']
                .map(state => [state, state]));
    }
    const socket = new EventTarget();
    const root = {dataset: {restaurant: 'demo', banglaAudio: '/assets/audio/tv-bn.wav',
        englishTestAudio: '/assets/audio/tv-en-test.wav', banglaNextAudio: '/assets/audio/tv-bn-next.wav',
        approvedBanglaAudio: approved ? '/assets/audio/bn-approved/' : undefined,
        displayUrl: '/display'},
        closest: () => socket, querySelector: selector => controls[selector.slice(6, -1)],
        querySelectorAll: () => [controls['test-bn'], controls['test-en']]};
    const output = [];
    const utterances = [];
    let wake;
    const synthesis = Object.assign(new EventTarget(), {
        getVoices: () => voices, resume() {},
        speak(utterance) {
            output.push('voice');
            utterances.push(utterance);
        },
        cancel() { output.push('cancel'); }
    });
    class Audio {
        state = 'running';
        currentTime = 0;
        destination = {};
        resume() {}
        createGain() {
            return {gain: {setValueAtTime() {}, linearRampToValueAtTime() {}}, connect() {}, disconnect() {}};
        }
        createOscillator() {
            return {frequency: {setValueAtTime() {}}, connect() {}, disconnect() {},
                start() { output.push('chime'); }, stop() { queueMicrotask(() => this.onended?.()); }};
        }
        decodeAudioData(path) {
            const standalone = path.endsWith('tv-en-test.wav') ? 'english-test'
                : path.endsWith('tv-bn-next.wav') ? 'next' : path.split('/').at(-1).replace(/\.mp3$/, '');
            return {standalone: standalone === 'tv-bn.wav' ? null : standalone, duration: 2, sampleRate: 48000,
                getChannelData: () => Float32Array.of(0.1, -0.1)};
        }
        createBufferSource() {
            return {connect() {}, disconnect() {},
                start(_, offset) {
                    output.push(this.buffer.standalone ?? namesByOffset.get(offset));
                    queueMicrotask(() => this.onended?.());
                },
                stop() {}};
        }
    }
    const storage = {getItem: key => data.get(key), setItem: (key, value) => data.set(key, value)};
    attachVoiceControls(root, {
        speechSynthesis: audioAvailable ? synthesis : null,
        SpeechSynthesisUtterance: class { constructor(text) { this.text = text; } },
        AudioContext: audioAvailable ? Audio : null,
        fetch: async path => path === '/display' ? {ok: true, json: async () => display}
            : {ok: assetsAvailable, arrayBuffer: async () => path, json: async () => indexes},
        sessionStorage: storage,
        setTimeout(callback) { wake = callback; }, clearTimeout() { wake = undefined; }, setInterval() {}
    });
    return {
        controls, output, utterances, synthesis,
        press: name => controls[name].dispatchEvent(new Event('click')),
        change: (name, value) => {
            controls[name].value = value;
            controls[name].dispatchEvent(new Event(name === 'volume' ? 'input' : 'change'));
        },
        send(calls, upcoming, voice, revision) {
            display = snapshot(calls, upcoming, voice, revision);
            socket.dispatchEvent(new Event('dineflex:refresh'));
        },
        gate(enabled, revision) {
            socket.dispatchEvent(Object.assign(new Event('dineflex:live'), {
                detail: JSON.stringify({type: 'queue-voice', enabled, revision})
            }));
        },
        reconnect() { socket.dispatchEvent(new Event('dineflex:refresh')); },
        manual(id, called, upcoming) {
            socket.dispatchEvent(Object.assign(new Event('dineflex:live'), {
                detail: JSON.stringify({type: 'queue-announce', id, called, upcoming})
            }));
        },
        wake() { assert.ok(wake); wake(); },
        finish: () => utterances.at(-1).onend()
    };
}

test('global OFF immediately cancels manual speech and ON ignores old calls and pending repeats', async () => {
    const tv = panel();
    await tick();
    tv.press('enable');
    await tick();
    tv.send([['15', 1]], []);
    await tick();
    tv.finish();
    await tick();
    tv.manual('manual-active', ['15'], []);
    await tick();
    assert.equal(tv.utterances.length, 2);
    tv.manual('manual-pending', ['15'], []);
    tv.gate(false, 1);
    assert.equal(tv.output.at(-1), 'cancel');
    assert.equal(tv.controls['audio-status'].textContent, 'off');
    await tick(); // The display endpoint still returned an old snapshot.
    assert.equal(tv.utterances.length, 2);
    tv.send([['15', 2, 2]], [], {enabled: false}, 1);
    await tick();
    tv.gate(true, 2);
    tv.send([['15', 2, 2]], [], {enabled: true}, 2);
    await tick();
    assert.equal(tv.utterances.length, 2);
    tv.send([['15', 3, 2]], [], {enabled: true}, 2);
    await tick();
    assert.equal(tv.utterances.length, 3);
    tv.finish();
});

test('a TV reconnecting after both toggles drops old repeats and accepts new calls', () => {
    const queue = announcementQueue();
    queue.update(snapshot());
    queue.update(snapshot([['15', 1]]));
    queue.start(queue.next(policy, 1000), 1000);
    const reconnected = announcementQueue(queue.progress());
    reconnected.update(snapshot([['15', 2, 2], ['16', 1, 0]], [], {}, 2));
    const next = reconnected.next(policy, 50000);
    assert.equal(next.serial, '16');
    reconnected.start(next, 50000);
    assert.equal(reconnected.next(policy, 50000).due, 80000);
});

test('identical serials from different business days have independent announcement progress', () => {
    const queue = announcementQueue();
    const oldCall = {serial: '1', businessDay: '2026-01-01', sequence: 1};
    const newCall = {serial: '1', businessDay: '2026-01-02', sequence: 1};
    queue.update(snapshot());
    queue.update({...snapshot(), calls: [oldCall]});
    const old = queue.next(policy, 1000);
    queue.start(old, 1000);
    queue.update({...snapshot(), calls: [oldCall, newCall]});
    const next = queue.next(policy, 2000);
    assert.equal(next.serial, '1');
    assert.notEqual(next.key, old.key);
    queue.start(next, 2000);
    assert.equal(queue.next(policy, 2000).due, 31000);
});

test('manual actions play grouped approved recordings in order and ignore duplicate frames', async t => {
    const voice = {language: 'bn', chime: false, upcoming: false};
    const tv = panel([bangla], new Map(), true, true,
        snapshot([['15', 1], ['16', 1]], ['17', '18', '19'], voice), true);
    await tick();
    tv.press('enable');
    const called = ['bn-called-start', 'bn-number-015', 'bn-and', 'bn-number-016', 'bn-called-end'];
    const upcoming = ['bn-upcoming-start', 'bn-number-017', 'bn-and', 'bn-number-018', 'bn-upcoming-end'];
    tv.manual('recall', ['15', '16'], []);
    tv.manual('recall', ['15', '16'], []);
    tv.manual('upcoming', [], ['17', '18', '19']);
    tv.manual('both', ['15', '16'], ['17', '18']);
    await tick();
    assert.deepEqual(tv.output, [...called, ...upcoming, ...called, ...upcoming]);
    assert.equal(tv.utterances.length, 0);
});

test('manual English audio drops waiting serials resolved while the called group plays', async () => {
    const tv = panel([english], new Map(), true, true,
        snapshot([['15', 1], ['16', 1]], ['17'], {chime: false}));
    await tick();
    tv.press('enable');
    tv.manual('both', ['15', '16'], ['17']);
    await tick();
    assert.equal(tv.utterances[0].text, 'Serial numbers 15 and 16. Please proceed to the reception.');
    tv.send([['15', 1], ['16', 1]], [], {chime: false});
    tv.finish();
    await tick();
    assert.equal(tv.utterances.length, 1);
});

test('approved audio handles Bangla test, calls, upcoming lists, recall and repeats with the same recordings', async t => {
    let now = 100000;
    t.mock.method(Date, 'now', () => now);
    const voice = {language: 'bn', chime: false, upcoming: true};
    const tv = panel([bangla], new Map(), true, true, snapshot([], [], voice), true);
    const call = (...numbers) => ['bn-called-start', ...numbers.map(value => 'bn-number-' + value), 'bn-called-end'];
    await tick();
    tv.press('enable');
    tv.press('test-bn');
    await tick();
    assert.deepEqual(tv.output.splice(0), call('015'));

    tv.send([['15', 1], ['16', 1]], ['17', '18'], voice);
    await tick();
    assert.deepEqual(tv.output.splice(0), [...call('015'), ...call('016'),
        'bn-upcoming-start', 'bn-number-017', 'bn-and', 'bn-number-018', 'bn-upcoming-end']);
    tv.send([['15', 2], ['16', 1]], ['17', '18'], voice);
    await tick();
    assert.deepEqual(tv.output.splice(0), call('015'));
    now += 30000;
    tv.wake();
    await tick();
    assert.deepEqual(tv.output.splice(0), [...call('015'), ...call('016')]);

    tv.send([['126', 1]], [], voice);
    await tick();
    assert.deepEqual(tv.output, call('001', '002', '006'));
    assert.equal(tv.utterances.length, 0);
});

test('Back allows ordinary navigation and waits to exit fullscreen before navigating', async () => {
    const link = Object.assign(new EventTarget(), {href: '/ops/queue'});
    const navigated = [];
    let leave;
    const page = {fullscreenElement: null, exitFullscreen: () => new Promise(resolve => { leave = resolve; }),
        location: {assign: url => navigated.push(url)}};
    attachBackNavigation(link, page);
    const click = () => Object.assign(new Event('click', {cancelable: true}), {button: 0});
    assert.equal(link.dispatchEvent(click()), true);
    page.fullscreenElement = {};
    assert.equal(link.dispatchEvent(click()), false);
    assert.deepEqual(navigated, []);
    leave();
    await tick();
    assert.deepEqual(navigated, ['/ops/queue']);
});

test('gates audio on activation and queues calls and recalls individually', async () => {
    const tv = panel([english], new Map(), true, true, snapshot([['14', 1]]));
    await tick();
    tv.press('enable');
    await tick();
    assert.deepEqual(tv.output, []);
    tv.send([['14', 1], ['15', 1], ['16', 1]]);
    await tick();
    assert.deepEqual(tv.output, ['chime', 'voice']);
    assert.equal(tv.utterances[0].text, 'Serial number 15, please proceed to the reception.');
    tv.finish();
    await tick();
    assert.deepEqual(tv.output, ['chime', 'voice', 'chime', 'voice']);
    assert.match(tv.utterances[1].text, /number 16/);
    tv.finish();
    tv.send([['15', 2], ['16', 1]]);
    tv.reconnect();
    await tick();
    assert.equal(tv.utterances.length, 3);
    assert.match(tv.utterances[2].text, /number 15/);
    tv.finish();
});

test('uses only recorded Bangla in fallback mode including native numbers and longer digit sequences', async () => {
    const data = new Map();
    const tv = panel([english], data);
    await tick();
    tv.press('enable');
    tv.change('language', 'bn');
    assert.equal(tv.controls['bangla-status'].textContent, 'fallback');
    tv.send([['A-15', 1], ['126', 1], ['Private Customer', 1]]);
    await tick();
    assert.deepEqual(tv.output, ['chime', 'start', 'A', '15', 'end', 'chime', 'start', '1', '2', '6', 'end']);
    tv.send([['A-15', 2], ['126', 1]]);
    await tick();
    assert.deepEqual(tv.output.slice(-5), ['chime', 'start', 'A', '15', 'end']);
    const reopened = panel([english], data, true, true, snapshot([['A-15', 2], ['126', 1]]));
    await tick();
    reopened.press('enable');
    reopened.reconnect();
    await tick();
    assert.deepEqual(reopened.output, []);
    reopened.press('test-bn');
    reopened.change('volume', '35');
    reopened.press('test-en');
    await tick();
    assert.deepEqual(reopened.output, ['chime', 'test', 'chime', 'english-test']);
    assert.equal(reopened.utterances.length, 0);
    reopened.change('language', 'en');
    reopened.send([['3', 1]]);
    await tick();
    assert.equal(reopened.utterances[0].text, 'Serial number 3, please proceed to the reception.');
    assert.equal(reopened.utterances[0].volume, 0.35);
    reopened.press('mute');
    assert.equal(reopened.controls.mute['aria-pressed'], 'true');
    assert.equal(reopened.controls['test-bn'].disabled, true);
    assert.equal(reopened.output.at(-1), 'cancel');
    reopened.send([]);
    reopened.press('mute');
    reopened.reconnect();
    await tick();
    assert.equal(reopened.utterances.length, 1);
});

test('English speaker test plays the local English recording without a browser voice', async () => {
    const tv = panel([]);
    await tick();
    tv.press('enable');
    tv.change('language', 'bn');
    tv.press('test-en');
    await tick();
    assert.deepEqual(tv.output, ['chime', 'english-test']);
    assert.equal(tv.utterances.length, 0);
    assert.equal(tv.controls.language.value, 'bn');
    const wav = readFileSync(new URL('tv-en-test.wav', asset));
    assert.equal(wav.toString('ascii', 0, 4), 'RIFF');
    assert.equal(wav.toString('ascii', 8, 12), 'WAVE');
    assert.equal(wav.readUInt32LE(4) + 8, wav.length);
});

test('updates the Bangla voice on voiceschanged, prefers bn-BD, and uses clips on voice failure', async () => {
    const voices = [english, {lang: 'bn'}];
    const tv = panel(voices);
    await tick();
    tv.press('enable');
    tv.change('language', 'bn');
    voices.push({lang: 'bn-IN', localService: true}, bangla);
    tv.synthesis.dispatchEvent(new Event('voiceschanged'));
    assert.equal(tv.controls['bangla-status'].hidden, true);
    tv.send([['A-15', 1]]);
    await tick();
    assert.equal(tv.utterances[0].voice, bangla);
    assert.equal(tv.utterances[0].text, 'সিরিয়াল নম্বর এ ১৫, অনুগ্রহ করে রিসেপশনে আসুন।');
    tv.utterances[0].onerror();
    await tick();
    assert.deepEqual(tv.output, ['chime', 'voice', 'start', 'A', '15', 'end']);
    assert.equal(tv.controls['bangla-status'].textContent, 'fallback');
    voices.splice(3, 1);
    tv.synthesis.dispatchEvent(new Event('voiceschanged'));
    tv.press('test-bn');
    await tick();
    assert.equal(tv.utterances[1].voice.lang, 'bn-IN');
    tv.finish();
});

test('announces the latest upcoming list once after calls, with the saved settings', async () => {
    const tv = panel();
    await tick();
    tv.press('enable');
    const voice = {upcoming: true, count: 1, chime: false, speed: 85, volume: 65};
    tv.send([['15', 1]], ['17', '18', '19'], voice);
    await tick();
    assert.match(tv.utterances[0].text, /number 15/);
    assert.equal(tv.utterances[0].rate, 0.85);
    assert.equal(tv.utterances[0].volume, 0.65);
    tv.finish();
    await tick();
    assert.equal(tv.utterances[1].text, 'Upcoming serial numbers 17 and 18. Please be ready.');
    tv.finish();
    tv.send([['15', 2]], ['17', '18', '19'], voice);
    await tick();
    tv.finish();
    await tick();
    assert.equal(tv.utterances.length, 3);
    assert.deepEqual(tv.output, ['voice', 'voice', 'voice']);
});

test('labels upcoming serials offline in Bangla and omits the reception instruction', async () => {
    const voice = {language: 'bn', upcoming: true, chime: false};
    const tv = panel([english], new Map(), true, true, snapshot([], [], voice));
    await tick();
    tv.press('enable');
    tv.send([['15', 1]], ['17', '18', '19'], voice);
    await tick();
    assert.deepEqual(tv.output, ['start', '15', 'end', 'next', 'start', '17', '18']);
    assert.equal(tv.utterances.length, 0);
    const next = readFileSync(new URL('tv-bn-next.wav', asset));
    assert.equal(next.toString('ascii', 0, 4), 'RIFF');
    assert.equal(next.toString('ascii', 8, 12), 'WAVE');
    const riffEnd = next.readUInt32LE(4) + 8;
    assert.ok(riffEnd <= next.length);
    let dataChunk;
    for (let offset = 12; offset + 8 <= riffEnd;) {
        const length = next.readUInt32LE(offset + 4);
        if (next.toString('ascii', offset, offset + 4) === 'data') {
            assert.ok(offset + 8 + length <= riffEnd);
            dataChunk = next.subarray(offset + 8, offset + 8 + length);
            break;
        }
        offset += 8 + length + (length % 2);
    }
    assert.ok(dataChunk?.some(byte => byte !== 0));
});

test('repeats independently and restores repeat limits after reload, with recalls and cancellation', () => {
    const voice = {...policy, count: 2, interval: 10};
    let queue = announcementQueue();
    queue.update(snapshot([], [], voice));
    queue.update(snapshot([['1', 1], ['2', 1]], [], voice));
    assert.equal(queue.next(voice, 0).serial, '1');
    queue.start(queue.next(voice, 0), 0);
    queue.start(queue.next(voice, 3000), 3000);
    assert.equal(queue.next(voice, 3000).due, 10000);
    queue = announcementQueue(queue.progress());
    queue.update(snapshot([['1', 1], ['2', 1], ['3', 1]], [], voice));
    assert.equal(queue.next(voice, 10000).serial, '3');
    queue.start(queue.next(voice, 10000), 10000);
    assert.equal(queue.next(voice, 10000).serial, '1');
    queue.start(queue.next(voice, 10000), 10000);
    queue.update(snapshot([['1', 1], ['3', 1]], [], voice));
    assert.equal(queue.next(voice, 13000).serial, '3');
    assert.equal(queue.next(voice, 13000).due, 20000);
    queue.update(snapshot([['1', 2], ['3', 1]], [], voice));
    assert.equal(queue.next(voice, 13000).serial, '1');
    queue.start(queue.next(voice, 13000), 13000);
    assert.equal(queue.next({...voice, untilResolved: true}, 23000).serial, '3');
    queue.start(queue.next({...voice, untilResolved: true}, 23000), 23000);
    assert.equal(queue.next({...voice, untilResolved: true}, 23000).serial, '1');
    queue.update(snapshot([], [], voice));
    assert.equal(queue.next(voice, 50000), null);
});

test('a restored serial gets a fresh announcement cycle without replaying old recalls', () => {
    const voice = {...policy, count: 1};
    const queue = announcementQueue();
    queue.update(snapshot([], [], voice));
    queue.update(snapshot([['15', 2]], [], voice));
    queue.start(queue.next(voice, 1000), 1000);
    queue.start(queue.next(voice, 1000), 1000);
    const reconnected = announcementQueue(queue.progress());
    reconnected.update(snapshot([['15', 3, 2]], [], voice));
    const next = reconnected.next(voice, 1000);
    assert.equal(next.serial, '15');
    reconnected.start(next, 1000);
    assert.equal(reconnected.next(voice, 1000), null);
});

test('a refresh resolves a queued call before it can play', async () => {
    const tv = panel();
    await tick();
    tv.press('enable');
    tv.send([['1', 1], ['2', 1]]);
    await tick();
    assert.equal(tv.utterances.length, 1);
    tv.send([['1', 1]]);
    tv.finish();
    await tick();
    assert.equal(tv.utterances.length, 1);
});

test('the TV remains usable when the browser or bundled audio cannot play Bangla', async () => {
    const tv = panel([english], new Map(), true, false);
    tv.press('enable');
    await tick();
    tv.press('test-bn');
    await tick();
    assert.deepEqual(tv.output, ['chime']);
    assert.equal(tv.controls['bangla-status'].textContent, 'speechError');
    const unavailable = panel([], new Map(), false);
    assert.equal(unavailable.controls.enable.disabled, true);
    assert.equal(unavailable.controls['bangla-status'].textContent, 'unavailable');
    assert.equal(unavailable.controls['audio-status'].textContent, 'unavailable');
});

test('bundled WAV has non-silent sample data at every indexed phrase, prefix and number', () => {
    const wav = readFileSync(new URL('tv-bn.wav', asset));
    assert.equal(wav.toString('ascii', 0, 4), 'RIFF');
    assert.equal(wav.toString('ascii', 36, 40), 'data');
    const sampleRate = wav.readUInt32LE(24);
    const expected = ['start', 'end', 'test', ...'ABCDEFGHIJKLMNOPQRSTUVWXYZ',
        ...Array.from({length: 100}, (_, index) => String(index))];
    assert.deepEqual(Object.keys(indexes).sort(), expected.sort());
    for (const [name, [offset, duration]] of Object.entries(indexes)) {
        const from = Math.round(offset * sampleRate) * 2 + 44;
        const length = Math.round(duration * sampleRate) * 2;
        assert.ok(from + length <= wav.length, name);
        assert.ok(wav.subarray(from, from + length).some(byte => byte !== 0), name);
    }
});
