package com.tdpham.navitvbrowser.browser

import android.view.KeyEvent

/**
 * Pure-Kotlin Android TV remote media key mapper and HTML5 video/audio control script builder.
 * Maps physical remote playback buttons (Play/Pause, Rewind, Fast-Forward, Stop, Next/Previous)
 * directly to the active HTML5 media player inside the current WebView tab.
 */
object WebMediaKeyController {

    const val SEEK_STEP_SECONDS = 10

    enum class MediaCommand {
        TOGGLE_PLAY_PAUSE,
        PLAY,
        PAUSE,
        REWIND,
        FAST_FORWARD,
        STOP,
        NEXT_TRACK,
        PREVIOUS_TRACK
    }

    enum class MediaOutcome {
        PLAYING,
        PAUSED,
        REWOUND,
        FORWARDED,
        STOPPED,
        NEXT,
        PREVIOUS,
        NO_MEDIA
    }

    fun mapKeyCodeToCommand(keyCode: Int): MediaCommand? {
        return when (keyCode) {
            KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> MediaCommand.TOGGLE_PLAY_PAUSE
            KeyEvent.KEYCODE_MEDIA_PLAY -> MediaCommand.PLAY
            KeyEvent.KEYCODE_MEDIA_PAUSE -> MediaCommand.PAUSE
            KeyEvent.KEYCODE_MEDIA_REWIND,
            KeyEvent.KEYCODE_MEDIA_STEP_BACKWARD,
            KeyEvent.KEYCODE_MEDIA_SKIP_BACKWARD -> MediaCommand.REWIND
            KeyEvent.KEYCODE_MEDIA_FAST_FORWARD,
            KeyEvent.KEYCODE_MEDIA_STEP_FORWARD,
            KeyEvent.KEYCODE_MEDIA_SKIP_FORWARD -> MediaCommand.FAST_FORWARD
            KeyEvent.KEYCODE_MEDIA_STOP -> MediaCommand.STOP
            KeyEvent.KEYCODE_MEDIA_NEXT -> MediaCommand.NEXT_TRACK
            KeyEvent.KEYCODE_MEDIA_PREVIOUS -> MediaCommand.PREVIOUS_TRACK
            else -> null
        }
    }

    fun parseJsOutcome(rawJsResult: String?): MediaOutcome {
        val clean = rawJsResult?.trim()?.trim('"')?.lowercase().orEmpty()
        return when (clean) {
            "playing" -> MediaOutcome.PLAYING
            "paused" -> MediaOutcome.PAUSED
            "rewound" -> MediaOutcome.REWOUND
            "forwarded" -> MediaOutcome.FORWARDED
            "stopped" -> MediaOutcome.STOPPED
            "next" -> MediaOutcome.NEXT
            "previous" -> MediaOutcome.PREVIOUS
            else -> MediaOutcome.NO_MEDIA
        }
    }

    /**
     * Generates a self-contained script that discovers the primary visible HTML5 `<video>`
     * (including open Shadow DOM trees) or `<audio>` element and executes [command].
     */
    fun buildMediaControlScript(command: MediaCommand, seekSeconds: Int = SEEK_STEP_SECONDS): String {
        val step = seekSeconds.coerceIn(5, 60)
        val cmdName = command.name.lowercase()
        return """
            (function() {
                var cmd = "$cmdName";
                var step = $step;
                function collectMedia(root, out) {
                    if (!root || !root.querySelectorAll) return;
                    var els = root.querySelectorAll('video, audio');
                    for (var i = 0; i < els.length; i++) out.push(els[i]);
                    var all = root.querySelectorAll('*');
                    for (var j = 0; j < all.length; j++) {
                        if (all[j].shadowRoot) collectMedia(all[j].shadowRoot, out);
                    }
                }
                function pickPrimary(list) {
                    if (!list.length) return null;
                    var best = null;
                    var bestScore = -1;
                    for (var i = 0; i < list.length; i++) {
                        var m = list[i];
                        var score = 0;
                        if (!m.paused && !m.ended) score += 100000;
                        if (m.tagName && m.tagName.toLowerCase() === 'video') score += 50000;
                        if (m.readyState >= 2) score += 10000;
                        var rect = m.getBoundingClientRect ? m.getBoundingClientRect() : { width: 0, height: 0 };
                        score += Math.min(40000, Math.round((rect.width || 0) * (rect.height || 0) / 100));
                        if (score > bestScore) {
                            bestScore = score;
                            best = m;
                        }
                    }
                    return best;
                }
                var mediaList = [];
                collectMedia(document, mediaList);
                var target = pickPrimary(mediaList);
                if (!target) return 'no_media';

                if (cmd === 'toggle_play_pause') {
                    if (target.paused || target.ended) {
                        try { var p = target.play(); if (p && p.catch) p.catch(function(){}); } catch (e) {}
                        return 'playing';
                    } else {
                        target.pause();
                        return 'paused';
                    }
                }
                if (cmd === 'play') {
                    try { var p2 = target.play(); if (p2 && p2.catch) p2.catch(function(){}); } catch (e) {}
                    return 'playing';
                }
                if (cmd === 'pause') {
                    target.pause();
                    return 'paused';
                }
                if (cmd === 'stop') {
                    target.pause();
                    try { target.currentTime = 0; } catch (e) {}
                    return 'stopped';
                }
                if (cmd === 'rewind') {
                    var nextBack = Math.max(0, (target.currentTime || 0) - step);
                    try { target.currentTime = nextBack; } catch (e) {}
                    return 'rewound';
                }
                if (cmd === 'fast_forward') {
                    var dur = isFinite(target.duration) && target.duration > 0 ? target.duration : ((target.currentTime || 0) + step);
                    var nextFwd = Math.min(dur, (target.currentTime || 0) + step);
                    try { target.currentTime = nextFwd; } catch (e) {}
                    return 'forwarded';
                }
                if (cmd === 'next_track') {
                    var nextBtn = document.querySelector('.ytp-next-button, button[aria-label*="Next" i], [data-testid*="next" i]');
                    if (nextBtn && typeof nextBtn.click === 'function') {
                        try { nextBtn.click(); return 'next'; } catch (e) {}
                    }
                    var d2 = isFinite(target.duration) && target.duration > 0 ? target.duration : ((target.currentTime || 0) + step);
                    try { target.currentTime = Math.min(d2, (target.currentTime || 0) + step); } catch (e) {}
                    return 'forwarded';
                }
                if (cmd === 'previous_track') {
                    var prevBtn = document.querySelector('.ytp-prev-button, button[aria-label*="Previous" i], [data-testid*="prev" i]');
                    if (prevBtn && typeof prevBtn.click === 'function') {
                        try { prevBtn.click(); return 'previous'; } catch (e) {}
                    }
                    try { target.currentTime = Math.max(0, (target.currentTime || 0) - step); } catch (e) {}
                    return 'rewound';
                }
                return 'no_media';
            })();
        """.trimIndent()
    }
}
