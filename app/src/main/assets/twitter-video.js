(() => {
    if (window.__TW_VIDEO_INSTALLED__) return;
    window.__TW_VIDEO_INSTALLED__ = true;

    const VIDEO_HOST_SEL = '[data-testid="videoComponent"], [data-testid="videoPlayer"], [data-testid="gifPlayer"]';
    const FULLSCREEN_PATH_RE = /^\/(?:[^/]+\/status\/\d+\/video(?:\/\d+)?|i\/immersive(?:[/_].*)?)\/?$/i;
    const FULLSCREEN_BTN_RE = /full\s*screen|expand/i;
    const INLINE_CTRL_RE = /mute|unmute|audio|volume|sound|caption|subtitle|setting|quality|speed|playback|scrub|seek|pause|replay/i;
    const OWN_BTN_SEL = ".tw-mod-dl-btn, .tw-mod-shot-btn, .tw-mod-img-dl-btn";

    let lastVideoTapAt = 0;
    let bypassNativeUntil = 0;
    let lastTrigger = null;

    const getCfg = () => window.__TWITTER_CONFIG__ || {};
    const queryWithinRoots = (roots, fullScan, sel) => window.__TW_FEATURES__?.queryWithinRoots?.(roots, fullScan, sel) || document.querySelectorAll(sel);

    function isFullscreenContext(v) {
        if (document.fullscreenElement || document.documentElement?.dataset?.twMediaFullscreen === "true") return true;
        if (FULLSCREEN_PATH_RE.test(location.pathname)) return true;
        return Boolean(v && v.closest?.('[data-testid="swipeToDismiss"], [role="dialog"]'));
    }

    function pauseOtherVideos(exceptVideo) {
        for (const v of document.querySelectorAll("video")) {
            if (v !== exceptVideo && !v.paused) {
                try { v.pause(); } catch (_) {}
            }
        }
    }

    function resolveTweetIdForContainer(container) {
        const article = container.closest?.('article[data-testid="tweet"]');
        if (article) {
            const fromFeatures = window.__TW_FEATURES__?.resolveVideoTweetId?.(article, container);
            if (fromFeatures) return fromFeatures;
        }
        const quoteLink = container.closest?.('[role="link"]')?.querySelector('a[href*="/status/"]')?.getAttribute("href");
        if (quoteLink) {
            const m = quoteLink.match(/\/status\/([0-9]+)/);
            if (m) return m[1];
        }
        const localLink = container.querySelector?.('a[href*="/status/"]')?.getAttribute("href");
        if (localLink) {
            const m = localLink.match(/\/status\/([0-9]+)/);
            if (m) return m[1];
        }
        return location.pathname.match(/\/status\/([0-9]+)/)?.[1] || null;
    }

    const TRUSTED_VIDEO_HOSTS = ["twimg.com", "x.com", "twitter.com"];
    function isTrustedVideoUrl(rawUrl) {
        if (typeof rawUrl !== "string" || !rawUrl) return false;
        try {
            const u = new URL(rawUrl);
            if (u.protocol !== "https:") return false;
            const host = u.hostname.toLowerCase();
            return TRUSTED_VIDEO_HOSTS.some((d) => host === d || host.endsWith("." + d));
        } catch (_) {
            return false;
        }
    }

    function resolvePlayablePayload(container) {
        const videoEl = container.querySelector?.("video") || null;
        const poster = videoEl?.getAttribute("poster") || container.querySelector?.('img[src*="pbs.twimg.com"]')?.getAttribute("src") || "";
        const tweetId = resolveTweetIdForContainer(container) || "";
        const meta = window.__TW_CACHE__?.getVideoMeta?.(tweetId, poster) || null;
        const rawSrc = videoEl?.currentSrc || videoEl?.getAttribute("src") || "";
        const directSrc = isTrustedVideoUrl(rawSrc) ? rawSrc : "";
        const metaUrl = isTrustedVideoUrl(meta?.url) ? meta.url : "";
        const metaHls = isTrustedVideoUrl(meta?.hlsUrl) ? meta.hlsUrl : "";
        const primaryUrl = metaUrl || directSrc || metaHls || "";
        if (!primaryUrl) return null;
        const fallbackUrl = (metaUrl && metaHls && metaHls !== primaryUrl)
            ? metaHls
            : (directSrc && directSrc !== primaryUrl ? directSrc : "");
        const isGif = Boolean(meta?.isGif || container.matches?.('[data-testid="gifPlayer"]') || container.closest?.('[data-testid="gifPlayer"]'));
        const positionMs = videoEl && Number.isFinite(videoEl.currentTime) && videoEl.currentTime > 0
            ? Math.round(videoEl.currentTime * 1000)
            : 0;
        return {
            videoEl,
            payload: {
                url: primaryUrl,
                fallbackUrl,
                tweetId,
                positionMs,
                muted: isGif,
                isGif,
                poster: meta?.poster || poster || "",
                handle: meta?.handle || ""
            }
        };
    }

    function shouldInterceptClick(target, container) {
        if (!target || target.closest?.(OWN_BTN_SEL)) return false;
        const ctrl = target.closest?.('button, [role="button"], [role="slider"], a[href]');
        if (!ctrl || !container.contains(ctrl)) return true;
        if (ctrl.matches?.('[role="slider"]')) return false;
        const label = (ctrl.getAttribute("aria-label") || ctrl.getAttribute("title") || "").trim();
        if (FULLSCREEN_BTN_RE.test(label)) return true;
        if (ctrl.tagName === "A") {
            const href = ctrl.getAttribute("href") || "";
            return /\/status\/\d+\/video/i.test(href) || /\/i\/immersive/i.test(href);
        }
        if (ctrl.tagName === "BUTTON") {
            return Boolean(ctrl.getAttribute("data-testid") === "playButton");
        }
        if (label && INLINE_CTRL_RE.test(label)) return false;
        const cr = ctrl.getBoundingClientRect();
        const vr = container.getBoundingClientRect();
        if (vr.width > 0 && vr.height > 0 && cr.width >= vr.width * 0.55 && cr.height >= vr.height * 0.45) {
            return true;
        }
        return ctrl.getAttribute("data-testid") === "playButton";
    }

    document.addEventListener("pointerdown", (e) => {
        if (e.isTrusted && e.target?.closest?.(VIDEO_HOST_SEL)) {
            lastVideoTapAt = Date.now();
        }
    }, { passive: true, capture: true });

    document.addEventListener("click", (e) => {
        if (!e.isTrusted || Date.now() < bypassNativeUntil) return;
        const cfg = getCfg();
        if (cfg.nativeVideoPlayer === false || typeof window.TwitterBridge?.openNativeVideo !== "function") return;
        const container = e.target?.closest?.(VIDEO_HOST_SEL);
        if (!container || isFullscreenContext(container)) return;
        if (!shouldInterceptClick(e.target, container)) return;

        const resolved = resolvePlayablePayload(container);
        if (!resolved) return;

        e.preventDefault();
        e.stopPropagation();
        e.stopImmediatePropagation();

        pauseOtherVideos(null);
        lastTrigger = {
            tweetId: resolved.payload.tweetId,
            videoEl: resolved.videoEl,
            container,
            target: e.target
        };
        window.TwitterBridge.openNativeVideo(JSON.stringify(resolved.payload));
    }, { capture: true });

    function guardInlineAutoplay(v, cfg) {
        if (!v.dataset.twAutoplayGuarded) {
            v.dataset.twAutoplayGuarded = "true";
            const player = v.closest?.(VIDEO_HOST_SEL) || v;
            player.addEventListener("pointerdown", () => {
                v.dataset.twUserPlayed = "true";
            }, { passive: true, capture: true });
            v.addEventListener("play", () => {
                if (!getCfg().disableVideoAutoplay) return;
                if (v.dataset.twUserPlayed === "true" || isFullscreenContext(v) || (Date.now() - lastVideoTapAt < 2500)) {
                    v.dataset.twUserPlayed = "true";
                    return;
                }
                v.pause();
            });
        }
        if (cfg.disableVideoAutoplay && !isFullscreenContext(v)) {
            v.autoplay = false;
            if (v.dataset.twUserPlayed !== "true" && !v.paused && (Date.now() - lastVideoTapAt >= 2500)) {
                v.pause();
            }
        }
    }

    function watchFullscreenVideo(v) {
        v.dataset.twUserPlayed = "true";
        pauseOtherVideos(v);
        if (v.dataset.twFsWatched === "true") return;
        v.dataset.twFsWatched = "true";

        let userPaused = false;
        let lastFsTapAt = 0;
        const fsHost = v.closest?.('[data-testid="swipeToDismiss"], [role="dialog"]') || v.parentElement || v;
        fsHost.addEventListener("pointerdown", () => { lastFsTapAt = Date.now(); }, { passive: true, capture: true });
        v.addEventListener("pause", () => {
            if (Date.now() - lastFsTapAt < 600) userPaused = true;
        });
        v.addEventListener("play", () => { userPaused = false; });

        const nudgePlay = () => {
            if (!v.isConnected || !isFullscreenContext(v) || userPaused || !v.paused || v.ended) return;
            if (v.readyState >= 1) {
                v.play().catch(() => {});
            }
        };
        v.addEventListener("loadeddata", nudgePlay, { once: true });
        v.addEventListener("canplay", nudgePlay, { once: true });
        setTimeout(nudgePlay, 350);
        setTimeout(nudgePlay, 1100);
    }

    function onDomPass(cfg, roots, fullScan) {
        const videos = queryWithinRoots(roots, fullScan, "video");
        for (const v of videos) {
            if (isFullscreenContext(v)) {
                watchFullscreenVideo(v);
            } else if (cfg.disableVideoAutoplay) {
                guardInlineAutoplay(v, cfg);
            }
        }
    }

    function onNativeClosed(tweetId, positionMs, fallbackToWeb) {
        const trig = lastTrigger;
        if (trig?.videoEl && trig.videoEl.isConnected) {
            try {
                trig.videoEl.pause();
                if (positionMs > 0 && trig.videoEl.readyState >= 1 && Number.isFinite(trig.videoEl.duration)) {
                    const sec = Math.min(positionMs / 1000, Math.max(0, trig.videoEl.duration - 0.1));
                    if (sec >= 0) trig.videoEl.currentTime = sec;
                }
            } catch (_) {}
        }
        if (fallbackToWeb && trig?.container?.isConnected) {
            bypassNativeUntil = Date.now() + 2500;
            const clickTarget = trig.target?.isConnected ? trig.target : trig.container;
            setTimeout(() => {
                try { clickTarget.click(); } catch (_) {}
            }, 60);
        }
        lastTrigger = null;
    }

    window.__TW_VIDEO__ = { onDomPass, onNativeClosed };
})();
