#!/usr/bin/env python3
"""Synthesizes the test Mosin-Nagant's sounds (assets/mosin/sounds/item/mosin_nagant/*.ogg).

No recordings: every sound is built from noise bursts, filtered bands and ringing metal
partials, so they can be shared freely and retuned here. They are mono (Minecraft only places
mono sounds in the world) and need numpy and ffmpeg with libvorbis:

    python3 tools/sounds/gen_mosin_sounds.py

    fire        the shot: a sharp crack, a low boom and a rolling tail
    bolt_open   handle turned up (clack), bolt drawn back (scrape), stop (clunk)
    bolt_close  bolt pushed home (scrape, clunk as the round chambers), handle down (clack)
    round_in    a round pressed past the magazine lips (click)
    dry_fire    the striker falling on an empty chamber (click)
"""
import pathlib
import subprocess
import tempfile
import wave

import numpy as np

RATE = 44100
OUT = pathlib.Path(__file__).resolve().parents[2] / "common/src/main/resources/assets/mosin/sounds/item/mosin_nagant"
RNG = np.random.default_rng(762)


def silence(seconds):
    return np.zeros(int(RATE * seconds))


def t_axis(n):
    return np.arange(n) / RATE


def noise(seconds):
    return RNG.standard_normal(int(RATE * seconds))


def band(signal, low, high):
    """Brick-wall band pass in the frequency domain (fine for short one-shot sounds)."""
    spectrum = np.fft.rfft(signal)
    freqs = np.fft.rfftfreq(len(signal), 1 / RATE)
    # Soft shoulders, so the filter doesn't ring.
    gain = np.ones_like(freqs)
    if low > 0:
        gain *= 1 / (1 + (low / np.maximum(freqs, 1)) ** 4)
    if high < RATE / 2:
        gain *= 1 / (1 + (freqs / high) ** 4)
    return np.fft.irfft(spectrum * gain, len(signal))


def envelope(n, attack, decay):
    t = t_axis(n)
    env = np.exp(-t / decay)
    if attack > 0:
        env *= np.clip(t / attack, 0, 1)
    return env


def ping(seconds, partials, decay):
    """Ringing metal: damped sine partials (frequency, level), a little detuned each time."""
    n = int(RATE * seconds)
    t = t_axis(n)
    out = np.zeros(n)
    for freq, level in partials:
        f = freq * (1 + RNG.uniform(-0.02, 0.02))
        out += level * np.sin(2 * np.pi * f * t + RNG.uniform(0, 2 * np.pi)) * np.exp(-t / (decay * RNG.uniform(0.8, 1.2)))
    return out


def clack(seconds=0.09, pitch=1.0, decay=0.018, body=0.6):
    """A hard metal-on-metal hit: a noise transient plus ringing partials."""
    n = int(RATE * seconds)
    hit = band(noise(seconds), 1500 * pitch, 9000) * envelope(n, 0.0003, 0.004)
    ring = ping(seconds, [(2300 * pitch, 1.0), (3900 * pitch, 0.6), (6100 * pitch, 0.35), (1150 * pitch, body)], decay)
    return hit * 1.4 + ring * 0.5


def scrape(seconds, low=1200, high=6000, rattle=38):
    """Steel sliding on steel: band-passed noise with a fast rattle in it."""
    n = int(RATE * seconds)
    t = t_axis(n)
    s = band(noise(seconds), low, high)
    wobble = 0.55 + 0.45 * np.abs(np.sin(2 * np.pi * rattle * t + RNG.uniform(0, 6)))
    swell = np.sin(np.pi * np.clip(t / seconds, 0, 1)) ** 0.6
    return s * wobble * swell


def place(track, sound, at, level=1.0):
    start = int(RATE * at)
    end = min(len(track), start + len(sound))
    track[start:end] += level * sound[:end - start]
    return track


def normalize(signal, peak_db):
    peak = np.max(np.abs(signal))
    return signal * (10 ** (peak_db / 20) / peak) if peak > 0 else signal


def fade_out(signal, seconds=0.01):
    n = int(RATE * seconds)
    signal[-n:] *= np.linspace(1, 0, n)
    return signal


def fire():
    length = 1.5
    track = silence(length)
    n = len(track)
    t = t_axis(n)
    # Crack: the supersonic snap and muzzle blast, very short and bright.
    crack = band(noise(0.012), 800, 14000) * envelope(int(RATE * 0.012), 0.0001, 0.0025)
    place(track, crack, 0, 2.2)
    # Blast body: dense noise, quickly darker.
    blast = band(noise(0.3), 150, 7000) * envelope(int(RATE * 0.3), 0.0008, 0.045)
    place(track, blast, 0.0005, 1.6)
    # Boom: a falling low thump.
    boom_t = t_axis(int(RATE * 0.35))
    freq = 55 + 75 * np.exp(-boom_t / 0.05)
    phase = 2 * np.pi * np.cumsum(freq) / RATE
    place(track, np.sin(phase) * envelope(len(boom_t), 0.002, 0.09), 0.001, 1.3)
    # Tail: the shot rolling off the surroundings, darker and longer, with two echoes.
    tail = band(noise(length), 100, 2200) * envelope(n, 0.03, 0.32)
    place(track, tail, 0.01, 0.5)
    for delay, level in ((0.11, 0.35), (0.27, 0.2)):
        echo = band(noise(0.6), 200, 3000) * envelope(int(RATE * 0.6), 0.004, 0.09)
        place(track, echo, delay, level)
    # Saturate a little for punch, as a close microphone would.
    track = np.tanh(track * 1.6)
    track *= np.clip((length - t) / 0.2, 0, 1)
    return normalize(track, -1.0)


def bolt_open():
    track = silence(0.36)
    place(track, clack(0.1, pitch=1.15, decay=0.012), 0.0, 0.8)      # handle turned up
    place(track, scrape(0.14, 1500, 6500, 41), 0.06, 0.35)            # bolt drawn back
    place(track, clack(0.14, pitch=0.8, decay=0.03, body=0.9), 0.2, 1.0)  # stop at the rear
    return fade_out(normalize(track, -2.0))


def bolt_close():
    track = silence(0.36)
    place(track, scrape(0.1, 1300, 6000, 47), 0.0, 0.35)              # bolt pushed forward
    place(track, clack(0.12, pitch=0.7, decay=0.025, body=1.0), 0.09, 1.0)  # round chambers, bolt home
    place(track, clack(0.1, pitch=1.25, decay=0.014), 0.19, 0.85)     # handle turned down
    return fade_out(normalize(track, -2.0))


def round_in():
    track = silence(0.16)
    place(track, scrape(0.04, 2500, 8000, 90), 0.0, 0.2)
    place(track, clack(0.1, pitch=1.6, decay=0.01, body=0.2), 0.035, 1.0)
    return fade_out(normalize(track, -4.0))


def dry_fire():
    track = silence(0.12)
    place(track, clack(0.1, pitch=1.4, decay=0.008, body=0.4), 0.0, 1.0)
    return fade_out(normalize(track, -5.0))


def write_ogg(name, signal):
    OUT.mkdir(parents=True, exist_ok=True)
    pcm = (np.clip(signal, -1, 1) * 32767).astype("<i2")
    with tempfile.TemporaryDirectory() as tmp:
        wav = pathlib.Path(tmp) / "sound.wav"
        with wave.open(str(wav), "wb") as w:
            w.setnchannels(1)
            w.setsampwidth(2)
            w.setframerate(RATE)
            w.writeframes(pcm.tobytes())
        subprocess.run(["ffmpeg", "-loglevel", "error", "-y", "-i", str(wav), "-c:a", "libvorbis", "-q:a", "5",
                        "-map_metadata", "-1", str(OUT / f"{name}.ogg")], check=True)
    print(OUT / f"{name}.ogg")


def main():
    for name, make in (("fire", fire), ("bolt_open", bolt_open), ("bolt_close", bolt_close), ("round_in", round_in), ("dry_fire", dry_fire)):
        write_ogg(name, make())


if __name__ == "__main__":
    main()
