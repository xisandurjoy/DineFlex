import {
    existsSync, mkdirSync, mkdtempSync, readFileSync, readdirSync, realpathSync,
    renameSync, rmdirSync, statSync, unlinkSync
} from "node:fs";
import { join, resolve } from "node:path";
import { spawnSync } from "node:child_process";
import { fileURLToPath } from "node:url";

const project = fileURLToPath(new URL("../", import.meta.url));
const sampleRate = 48000;
const frameSize = sampleRate / 100;
const silencePower = 32768 ** 2 * 10 ** (-42 / 10);
const separator = Math.round(1.10 * sampleRate);
const padding = 0.08 * sampleRate;
const ffmpeg = process.env.FFMPEG_PATH || "ffmpeg";
const usage = "Usage: node ttsmaker-bangla/split.mjs <batch-1.mp3> <batch-2.mp3> <batch-3.mp3>";
const phraseNames = ["bn-called-start.mp3", "bn-called-end.mp3", "bn-upcoming-start.mp3",
    "bn-upcoming-end.mp3", "bn-and.mp3"];
const numberNames = Array.from({ length: 100 }, (_, i) => "bn-number-" + String(i).padStart(3, "0") + ".mp3");

function runFfmpeg(args, input) {
    const result = spawnSync(ffmpeg, ["-hide_banner", "-loglevel", "error", ...args], {
        input, maxBuffer: 128 * 1024 * 1024, windowsHide: true
    });
    if (result.error?.code === "ENOENT") {
        throw new Error("FFmpeg is required. Put ffmpeg on PATH or set FFMPEG_PATH to its executable.");
    }
    if (result.error) throw result.error;
    if (result.status !== 0) {
        throw new Error(result.stderr.toString("utf8").trim() || "FFmpeg failed.");
    }
    return result.stdout;
}

function batchNames() {
    const lines = readFileSync(join(project, "ttsmaker-bangla-batch.csv"), "utf8")
        .replace(/^\uFEFF/, "").trimEnd().split(/\r?\n/);
    const names = lines.slice(1).map(row => /^([a-z0-9-]+\.mp3),"[^"]+"$/.exec(row)?.[1]);
    const expected = [...phraseNames, ...numberNames];
    if (lines[0] !== "filename,text" || names.length !== expected.length ||
        names.some((name, index) => name !== expected[index])) {
        throw new Error("The CSV filenames or row order do not match the paste-ready batches.");
    }
    return [names.slice(5, 55), names.slice(55), names.slice(0, 5)];
}

function findClips(pcm) {
    const length = pcm.length / 2;
    const clips = [];
    let start = null;
    let end = 0;
    for (let offset = 0; offset < length; offset += frameSize) {
        const size = Math.min(length - offset, frameSize);
        let power = 0;
        for (let i = offset; i < offset + size; i++) power += pcm.readInt16LE(i * 2) ** 2;
        if (power <= size * silencePower) continue;

        if (start === null || offset - end >= separator) {
            if (start !== null) clips.push({ start, end });
            start = offset;
        }
        end = offset + size;
    }
    if (start !== null) clips.push({ start, end });
    return clips;
}

function main() {
    const args = process.argv.slice(2);
    if (args.length === 1 && args[0] === "--help") {
        console.log(usage);
        return;
    }
    if (args.length !== 3) throw new Error(usage);
    const inputs = args.map(path => realpathSync(resolve(path)));
    if (new Set(inputs).size !== 3 || inputs.some(path => !statSync(path).isFile() || !/\.mp3$/i.test(path))) {
        throw new Error("Supply three distinct MP3 files in batch order.");
    }
    const staging = join(project, "checkpoints");
    const destination = join(staging, "ttsmaker-bangla-clips");
    if (existsSync(destination)) throw new Error("Staging already exists: " + destination);
    const batches = batchNames().map((names, index) => {
        const pcm = runFfmpeg(["-i", inputs[index], "-map", "0:a:0", "-ac", "1", "-ar", String(sampleRate),
            "-f", "s16le", "pipe:1"]);
        const clips = findClips(pcm);
        if (clips.length !== names.length) {
            throw new Error("Batch " + (index + 1) + ": expected " + names.length + " clips, found " + clips.length +
                ". Check the input order and make sure the 1.5-second pause tags were interpreted.");
        }
        const short = clips.findIndex(({ start, end }) => end - start < 0.08 * sampleRate);
        if (short !== -1) throw new Error("Batch " + (index + 1) + ": clip " + (short + 1) + " is too short.");
        return { names, pcm, clips };
    });

    mkdirSync(staging, { recursive: true });
    const temporary = mkdtempSync(join(staging, ".ttsmaker-"));
    try {
        for (const { names, pcm, clips } of batches) {
            clips.forEach(({ start, end }, index) => {
                const speech = pcm.subarray(Math.max(0, start - padding) * 2, (end + padding) * 2);
                runFfmpeg(["-f", "s16le", "-ar", String(sampleRate), "-ac", "1", "-i", "pipe:0",
                    "-c:a", "libmp3lame", "-q:a", "2", join(temporary, names[index])], speech);
            });
        }
        renameSync(temporary, destination);
    } catch (error) {
        for (const name of readdirSync(temporary)) unlinkSync(join(temporary, name));
        rmdirSync(temporary);
        throw error;
    }
    console.log("Validated 50 + 50 + 5 clips and staged 105 MP3s in " + destination);
}

try {
    main();
} catch (error) {
    console.error(error.message);
    process.exitCode = 1;
}
