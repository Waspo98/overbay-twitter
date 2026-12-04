(() => {
    if (window.__TW_VIEWPORT_INSTALLED__) return;
    window.__TW_VIEWPORT_INSTALLED__ = true;

    const INPUT_EVENTS = ["pointerdown", "touchstart", "wheel"];
    const DEFAULT_VIEWPORT_META = "width=device-width,initial-scale=1,maximum-scale=1,user-scalable=0,viewport-fit=cover";

    function getActiveHomeTabName() {
        if (!location.pathname.startsWith("/home")) return null;
        const tab = document.querySelector(
            '[data-testid="primaryColumn"] [role="tablist"] [role="tab"][aria-selected="true"], ' +
            '[role="tablist"] [role="tab"][aria-selected="true"]'
        );
        return (tab?.textContent || "").replace(/\s+/g, " ").trim() || null;
    }

    function getArticleTweetId(art) {
        let fallback = null;
        for (const l of art.querySelectorAll('a[href*="/status/"]')) {
            const href = l.getAttribute("href") || "";
            const m = href.match(/\/status\/([0-9]+)(?:\/|\?|$)/);
            if (!m) continue;
            const quoteCard = l.closest('[role="link"]');
            if (!quoteCard || !art.contains(quoteCard)) return m[1];
            if (!fallback && href.endsWith(`/status/${m[1]}`)) fallback = m[1];
        }
        return fallback;
    }

    function findVisibleAnchorTweet() {
        const vh = window.innerHeight || 800;
        const topInset = window.__TW_CHROME__?.getNavInsetTopDp?.() || 0;
        const minBottom = 76 + topInset;
        for (const art of document.querySelectorAll('article[data-testid="tweet"]')) {
            const r = art.getBoundingClientRect();
            const id = r.height > 0 && r.bottom > minBottom && r.top < vh ? getArticleTweetId(art) : null;
            if (id) return { id, top: Math.round(r.top) };
        }
        return null;
    }

    function scrollToTweetAnchor(anchor) {
        const id = anchor?.id && /^[0-9]+$/.test(String(anchor.id)) ? String(anchor.id) : null;
        if (!id) return false;
        for (const art of document.querySelectorAll('article[data-testid="tweet"]')) {
            if (getArticleTweetId(art) !== id) continue;
            const r = art.getBoundingClientRect();
            if (r.height <= 0) continue;
            const delta = r.top - (typeof anchor.top === "number" ? anchor.top : 88);
            if (Math.abs(delta) > 8) {
                window.scrollBy(0, delta);
                window.__TW_CHROME__?.syncScrollBaseline?.();
            }
            return true;
        }
        return false;
    }

    window.__twCaptureLocation = function () {
        const anchor = findVisibleAnchorTweet();
        return {
            url: location.href,
            scrollY: Math.round(window.scrollY || 0),
            anchorTweetId: anchor?.id || null,
            anchorTop: anchor?.top ?? null,
            activeHomeTab: getActiveHomeTabName()
        };
    };

    let reflowRaf = 0;
    let reflowTimers = [];
    let reflowOrigMeta = null;
    let reflowCleanup = null;
    let reflowMoved = false;

    window.__twCancelReflow = function () {
        if (reflowRaf) {
            cancelAnimationFrame(reflowRaf);
            reflowRaf = 0;
        }
        for (const id of reflowTimers) clearTimeout(id);
        reflowTimers = [];
        reflowCleanup?.();
        reflowCleanup = null;
        if (reflowOrigMeta !== null) {
            document.querySelector('meta[name="viewport"]')?.setAttribute("content", reflowOrigMeta);
            reflowOrigMeta = null;
        }
    };

    window.__twReflowViewport = function (expectedWidthDp) {
        window.__twCancelReflow();
        const anchor = findVisibleAnchorTweet();
        const meta = document.querySelector('meta[name="viewport"]');
        const rawW = Math.round(Number(expectedWidthDp) || 0);
        const targetW = rawW > 0 ? Math.max(320, rawW) : 0;
        reflowMoved = false;
        const onMove = () => { reflowMoved = true; };
        for (const ev of INPUT_EVENTS) window.addEventListener(ev, onMove, { passive: true, once: true });
        reflowCleanup = () => { for (const ev of INPUT_EVENTS) window.removeEventListener(ev, onMove); };
        if (meta && targetW > 0) {
            reflowOrigMeta = meta.getAttribute("content") || DEFAULT_VIEWPORT_META;
            meta.setAttribute(
                "content",
                `width=${targetW},initial-scale=1,maximum-scale=1,user-scalable=0,viewport-fit=cover`
            );
        }
        reflowRaf = requestAnimationFrame(() => {
            reflowRaf = 0;
            if (meta && reflowOrigMeta !== null) {
                meta.setAttribute("content", reflowOrigMeta);
                reflowOrigMeta = null;
            }
            window.dispatchEvent(new Event("resize"));
            window.dispatchEvent(new Event("orientationchange"));
            const finish = (finalPass) => {
                if (!reflowMoved) scrollToTweetAnchor(anchor);
                window.__TW_RUN_DOM_PASS__?.();
                if (finalPass) {
                    reflowCleanup?.();
                    reflowCleanup = null;
                }
            };
            reflowTimers = [setTimeout(() => finish(false), 120), setTimeout(() => finish(true), 300)];
        });
    };

    window.__twCheckLayoutAligned = function (expectWide, expectedWidthDp, expectedDpr) {
        if (!document.querySelector('[data-testid="primaryColumn"], main[role="main"]')) return true;
        const iw = window.innerWidth || document.documentElement?.clientWidth || 0;
        const targetW = Number(expectedWidthDp) || 0;
        const targetDpr = Number(expectedDpr) || 0;
        const dpr = window.devicePixelRatio || 0;
        const widthClose = targetW <= 0 || Math.abs(iw - targetW) <= Math.max(32, targetW * 0.12);
        const dprClose = targetDpr <= 0 || dpr <= 0 || Math.abs(dpr - targetDpr) <= Math.max(0.12, targetDpr * 0.05);
        const hasBottomBar = Boolean(document.querySelector('[data-testid="BottomBar"]'));
        const hasSidePrimaryNav = Boolean(document.querySelector('header[role="banner"] nav[aria-label="Primary"]'));
        return expectWide
            ? (iw >= 490 && widthClose && dprClose && !hasBottomBar)
            : (iw > 0 && iw < 500 && widthClose && dprClose && !hasSidePrimaryNav);
    };

    let restoreCancelled = false;
    let restoreStartedAt = 0;
    let restoreInputBound = false;

    function tryApplyPendingScrollRestore() {
        const st = window.__TWITTER_RESTORE_STATE__;
        if (!st || restoreCancelled) {
            window.__TWITTER_RESTORE_STATE__ = null;
            return;
        }
        if (!restoreInputBound) {
            restoreInputBound = true;
            for (const ev of INPUT_EVENTS) {
                window.addEventListener(ev, () => { restoreCancelled = true; }, { passive: true, once: true });
            }
        }
        if (!restoreStartedAt) restoreStartedAt = Date.now();
        if (Date.now() - restoreStartedAt > 6500) {
            window.__TWITTER_RESTORE_STATE__ = null;
            return;
        }
        if (location.pathname.startsWith("/home") && st.activeHomeTab) {
            const activeName = getActiveHomeTabName();
            if (!activeName || activeName.toLowerCase() !== String(st.activeHomeTab).trim().toLowerCase()) return;
            st.activeHomeTab = null;
        }
        if (st.anchorTweetId && scrollToTweetAnchor({ id: st.anchorTweetId, top: st.anchorTop })) {
            st.anchorTweetId = null;
            st.scrollY = 0;
            window.__TWITTER_RESTORE_STATE__ = null;
            return;
        }
        if (!location.pathname.startsWith("/home") && st.scrollY > 40) {
            const maxScroll = (document.documentElement?.scrollHeight || 0) - (window.innerHeight || 0);
            if (maxScroll >= st.scrollY * 0.85) {
                window.scrollTo(0, st.scrollY);
                window.__TW_CHROME__?.syncScrollBaseline?.();
                st.scrollY = 0;
                window.__TWITTER_RESTORE_STATE__ = null;
            }
        } else if (!st.anchorTweetId && !st.activeHomeTab) {
            window.__TWITTER_RESTORE_STATE__ = null;
        }
    }

    const MEDIA_ACT_SEL = '[data-testid="reply"],[data-testid="retweet"],[data-testid="unretweet"],[data-testid="like"],[data-testid="unlike"],[data-testid="bookmark"],[data-testid="removeBookmark"]';
    const MEDIA_PATH_RE = /^\/(?:[^/]+\/status\/\d+\/(?:photo|video)(?:\/\d+)?|i\/immersive(?:[/_].*)?|(?!(?:hashtag|explore|search|settings|compose|notifications|messages|home|i|lists|communities)\/)[^/]+\/(?:photo|header_photo))\/?$/i;
    let lastMediaFullscreen = null;

    function hasLargeMediaIn(container, vw, vh) {
        if (!container || container.querySelector?.('[data-testid="tweetTextarea_0"]')) return false;
        for (const el of container.querySelectorAll('video, img[src*="/media/"]')) {
            const r = el.getBoundingClientRect();
            if (r.width >= vw * 0.6 && r.height >= 160 && r.top < vh && r.bottom > 0) return true;
        }
        return false;
    }

    function findMediaBottomBars(vw, vh, threshold, isMediaPath) {
        const out = [], seen = new Set();
        for (const btn of document.querySelectorAll(MEDIA_ACT_SEL)) {
            if (btn.closest?.('article[data-testid="tweet"]')) {
                const dlg = btn.closest?.('[data-testid="swipeToDismiss"], [role="dialog"]');
                if (!dlg || (!isMediaPath && !dlg.matches?.('[data-testid="swipeToDismiss"]') && !hasLargeMediaIn(dlg, vw, vh))) continue;
            }
            const grp = btn.closest?.('[role="group"]');
            let row = grp || btn.parentElement;
            if (!grp) {
                for (let p = btn.parentElement, h = 0; p && h < 4 && p !== document.body; p = p.parentElement, h++) {
                    if (p.querySelectorAll?.(MEDIA_ACT_SEL).length >= 2) { row = p; break; }
                }
            }
            if (!row || seen.has(row)) continue;
            const r = row.getBoundingClientRect();
            if (r.height > 0 && r.height < vh * 0.45 && r.top > vh * 0.45 && r.bottom >= threshold) {
                seen.add(row);
                out.push(row);
            }
        }
        return out;
    }

    function syncMediaModalChrome(topInset, inset, vw, vh) {
        const root = document.documentElement;
        if (!root || vh <= 0) return;
        const threshold = vh - Math.max(inset, 0) - 44;
        const isMediaPath = MEDIA_PATH_RE.test(location.pathname);
        const hasSwipe = Boolean(document.querySelector('[data-testid="swipeToDismiss"]'));
        const bars = findMediaBottomBars(vw, vh, threshold, isMediaPath);
        let hasFullscreenVideo = false;
        if (!hasSwipe && bars.length === 0) {
            for (const v of document.querySelectorAll("video")) {
                if (v.closest?.('article[data-testid="tweet"]')) continue;
                const vr = v.getBoundingClientRect();
                if (vr.width >= vw * 0.7 && vr.height >= 120 && vr.top < vh && vr.bottom > 0) { hasFullscreenVideo = true; break; }
            }
        }
        const isMediaFs = hasSwipe || bars.length > 0 || hasFullscreenVideo || isMediaPath;
        const fsFlag = isMediaFs ? "true" : "false";
        if (root.dataset.twMediaFullscreen !== fsFlag) root.dataset.twMediaFullscreen = fsFlag;
        const wasMediaFs = lastMediaFullscreen === true;
        if (lastMediaFullscreen !== isMediaFs) {
            lastMediaFullscreen = isMediaFs;
            window.TwitterBridge?.setMediaOverlayActive?.(isMediaFs);
        }
        if (!isMediaFs) {
            if (wasMediaFs) {
                for (const el of document.querySelectorAll('[data-tw-media-top-offset="true"]')) el.removeAttribute("data-tw-media-top-offset");
                for (const el of document.querySelectorAll('[data-tw-media-bottom-pad="true"]')) el.removeAttribute("data-tw-media-bottom-pad");
            }
            return;
        }

        if (topInset > 0) {
            for (const btn of document.querySelectorAll('[aria-label="Close"], [aria-label="Back"], [data-testid="app-bar-close"], [data-testid="app-bar-back"]')) {
                if (btn.closest?.('[data-testid="TopNavBar"], [data-testid="Drawer"], article[data-testid="tweet"]')) continue;
                if (btn.getAttribute("data-tw-media-top-offset") === "true") continue;
                const r = btn.getBoundingClientRect();
                if (r.height > 0 && r.height <= 64 && r.top >= -4 && r.top < topInset - 2) {
                    btn.setAttribute("data-tw-media-top-offset", "true");
                }
            }
        }
        if (inset <= 0) return;

        const targets = bars.length > 0 ? bars : Array.from(document.querySelectorAll('[role="slider"]')).filter((s) => !s.closest?.('article[data-testid="tweet"]'));
        for (const bar of targets) {
            if (bar.closest?.('[data-tw-media-bottom-pad="true"]')) continue;
            const br = bar.getBoundingClientRect();
            if (br.height <= 0 || br.top <= vh * 0.45 || br.bottom < threshold) continue;
            let dock = bar;
            for (let cur = bar.parentElement, hops = 0; cur && hops < 4 && cur !== document.body && cur.id !== "layers"; cur = cur.parentElement, hops++) {
                if (cur.matches?.('[data-testid="swipeToDismiss"], [role="dialog"], main') || cur.querySelector?.('video, img[src*="/media/"]')) break;
                const cr = cur.getBoundingClientRect();
                if (cr.height <= 0 || cr.height > Math.min(360, vh * 0.48)) break;
                if (cr.bottom >= threshold) {
                    dock = cur;
                    const pos = getComputedStyle(cur).position;
                    if (pos === "fixed" || pos === "absolute") break;
                }
            }
            if (dock === bar && bar.getAttribute("role") === "slider") continue;
            if (dock.getAttribute("data-tw-media-bottom-pad") === "true") continue;
            const baseH = Math.round(dock.getBoundingClientRect().height);
            const origPad = Math.round(parseFloat(getComputedStyle(dock).paddingBottom) || 0);
            if (baseH > 0) {
                dock.style.setProperty("--tw-media-base-h", `${baseH}px`);
                dock.style.setProperty("--tw-media-orig-pad", `${origPad}px`);
                dock.setAttribute("data-tw-media-bottom-pad", "true");
            }
        }
    }

    window.__TW_VIEWPORT__ = { tryApplyPendingScrollRestore, syncMediaModalChrome };
})();
