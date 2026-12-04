(() => {
    if (window.__TW_FEATURES_INSTALLED__) return;
    window.__TW_FEATURES_INSTALLED__ = true;

    const DOWNLOAD_PATH = "M12 16l-5-5 1.41-1.41L11 12.17V4h2v8.17l2.59-2.58L17 11l-5 5zm-7 2h14v2H5v-2z";
    const CAMERA_SVG = '<svg viewBox="0 0 24 24" aria-hidden="true"><path d="M5 6.5Q2.75 6.5 2.75 8.75v8.5Q2.75 19.5 5 19.5h14q2.25 0 2.25-2.25v-8.5Q21.25 6.5 19 6.5h-2.8L15 4.5H9L7.8 6.5Z"/><circle cx="12" cy="13" r="3.4"/></svg>';
    const SUGGESTED_FEEDS = new Set([
        "nfl", "nba", "nhl", "mlb", "baseball", "college football", "cfb", "soccer",
        "trending", "news", "sports", "entertainment", "gaming", "technology", "politics",
        "business", "finance", "music", "cricket", "golf", "tennis", "f1", "nascar",
        "ufc", "boxing", "wwe", "olympics"
    ]);
    const EXTERNAL_SKIP_RE = /^https?:\/\/([^/]+\.)?(x|twitter)\.com\//i;
    const HANDLE_FALLBACK_RE = /@([A-Za-z0-9_]{1,15})/;
    const NON_PROFILE_PATH_RE = /^\/(home|explore|search|notifications|messages|compose|settings|i)(?:\/|$)/i;
    const PROFILE_LINK_SELECTOR = '[data-testid="UserDescription"] a[href^="http"], [data-testid="UserProfileHeader_Items"] a[href^="http"], [data-testid="UserUrl"] a[href^="http"]';
    const PLAY_BTN_LABEL_RE = /^play(?:\s+(?:video|media|clip))?$/i;
    const VIDEO_HOST_SEL = '[data-testid="videoComponent"], [data-testid="videoPlayer"], [data-testid="gifPlayer"], [data-testid="swipeToDismiss"], [role="dialog"]';
    const videoRecoveryMap = new WeakMap();

    let hasAppliedInitialDefault = false, userPickedTabOnSession = false, homeFirstSeenAt = 0;
    let lastDefaultHomeFeed = null, lastReportedFeedsSig = "";

    const getCfg = () => window.__TWITTER_CONFIG__ || {};
    const bindLongPress = (...args) => window.__TW_BIND_LONG_PRESS__?.(...args);

    function queryWithinRoots(roots, fullScan, selector) {
        if (fullScan) return document.querySelectorAll(selector);
        const out = [], seen = new Set();
        for (const r of roots) {
            if (!r.isConnected) continue;
            if (r.matches?.(selector) && !seen.has(r)) { seen.add(r); out.push(r); }
            const nested = r.querySelectorAll?.(selector);
            if (nested?.length) for (const n of nested) if (!seen.has(n)) { seen.add(n); out.push(n); }
        }
        return out;
    }

    function createIconBtn(cls, label, onClick, svgHtml = `<svg viewBox="0 0 24 24"><path d="${DOWNLOAD_PATH}"></path></svg>`) {
        const btn = document.createElement("button");
        btn.type = "button"; btn.className = cls; btn.dataset.twOwn = "1";
        btn.setAttribute("aria-label", label); btn.innerHTML = svgHtml;
        btn.addEventListener("click", (e) => { e.preventDefault(); e.stopPropagation(); btn.blur?.(); onClick(); });
        return btn;
    }

    function classifyHomeFeed(tab, key) {
        if (key === "for you" || key === "following") return "CORE";
        const href = (tab.getAttribute("href") || tab.querySelector("a")?.getAttribute("href") || "").toLowerCase();
        const cached = window.__TW_CACHE__?.getFeedKind?.(key);
        if (cached === "list" || href.includes("/lists/")) return "LIST";
        return (cached === "suggested" || SUGGESTED_FEEDS.has(key)) ? "SUGGESTED" : "LIST";
    }

    function markAddFeedButton(tablist) {
        const sib = tablist.nextElementSibling;
        const markSib = Boolean(
            sib && !sib.hasAttribute("data-tw-add-feed-btn") && !sib.querySelector('[role="tab"]') &&
            sib.querySelector("svg") && sib.getBoundingClientRect().width <= 84
        );
        for (const el of tablist.querySelectorAll('a, button, [role="button"]')) {
            if (!el.closest('[role="tab"]') && !el.querySelector('[role="tab"]')) {
                const target = el.closest('[role="tablist"] > *') || el;
                if (!target.hasAttribute("data-tw-add-feed-btn")) {
                    target.setAttribute("data-tw-add-feed-btn", "true");
                    target.style.order = "9999";
                }
            }
        }
        if (markSib) sib.setAttribute("data-tw-add-feed-btn", "true");
    }

    function handleHomeTabs(cfg, tabsDirty) {
        if (!location.pathname.startsWith("/home")) return false;
        if (homeFirstSeenAt === 0) homeFirstSeenAt = Date.now();
        const waitingForCustomDefault = !hasAppliedInitialDefault && !userPickedTabOnSession && (Date.now() - homeFirstSeenAt < 4000);
        if (!tabsDirty && !waitingForCustomDefault) return false;

        const tablist = document.querySelector('[data-testid="primaryColumn"] [role="tablist"]') || document.querySelector('[role="tablist"]');
        const tabs = tablist ? tablist.querySelectorAll('[role="tab"]') : [];
        if (!tablist || tabs.length === 0) return false;

        if (!tablist.dataset.twTabTapBound) {
            tablist.dataset.twTabTapBound = "1";
            tablist.addEventListener("pointerdown", (e) => {
                if (e.isTrusted && e.target?.closest?.('[role="tab"]')) {
                    userPickedTabOnSession = true;
                    hasAppliedInitialDefault = true;
                }
            }, { passive: true });
        }

        const hidden = new Set((cfg.hiddenHomeFeeds || []).map((s) => String(s).trim().toLowerCase()));
        const pinned = new Set((cfg.pinnedHomeFeeds || []).map((s) => String(s).trim().toLowerCase()));
        const order = new Map((cfg.homeFeedOrder || []).map((s, i) => [String(s).trim().toLowerCase(), i]));
        const entries = [];
        for (let i = 0; i < tabs.length; i++) {
            const tab = tabs[i];
            const name = (tab.textContent || "").replace(/\s+/g, " ").trim();
            if (!name) continue;
            const key = name.toLowerCase();
            const kind = classifyHomeFeed(tab, key);
            const target = tab.parentElement?.getAttribute("role") === "presentation" ? tab.parentElement : tab;
            entries.push({
                tab, target, name, key, kind, domIdx: i,
                visible: !hidden.has(key) && !(kind === "SUGGESTED" && cfg.stripSuggestedHomeFeeds !== false && !pinned.has(key))
            });
        }
        if (entries.length === 0) return false;
        if (entries.every((e) => !e.visible)) entries[0].visible = true;

        const sig = JSON.stringify(entries.map((e) => ({ name: e.name, kind: e.kind })));
        if (sig !== lastReportedFeedsSig) {
            lastReportedFeedsSig = sig;
            window.TwitterBridge?.reportHomeFeeds?.(sig);
        }

        markAddFeedButton(tablist);
        const sorted = [...entries].sort((a, b) => (order.get(a.key) ?? 1000 + a.domIdx) - (order.get(b.key) ?? 1000 + b.domIdx));
        sorted.forEach((e, idx) => {
            const ord = String(idx);
            if (e.target.style.order !== ord) e.target.style.order = ord;
            if (e.visible) e.target.removeAttribute("data-tw-feed-hidden");
            else if (e.target.getAttribute("data-tw-feed-hidden") !== "true") e.target.setAttribute("data-tw-feed-hidden", "true");
        });

        const visible = sorted.filter((e) => e.visible);
        const activeVisible = visible.some((e) => e.tab.getAttribute("aria-selected") === "true");
        const restoreTab = window.__TWITTER_RESTORE_STATE__?.activeHomeTab || null;
        if (visible.length > 0 && ((!hasAppliedInitialDefault && !userPickedTabOnSession) || !activeVisible)) {
            const wantKey = String(restoreTab || cfg.defaultHomeFeed || "For you").trim().toLowerCase();
            const exact = visible.find((e) => e.key === wantKey);
            const pick = exact || (!activeVisible ? visible[0] : null);
            const needsClick = Boolean(pick && pick.tab.getAttribute("aria-selected") !== "true");
            if (needsClick) pick.tab.click();
            if (exact && restoreTab && !needsClick && window.__TWITTER_RESTORE_STATE__) {
                window.__TWITTER_RESTORE_STATE__.activeHomeTab = null;
            }
            if (exact || wantKey === "for you" || wantKey === "following" || (Date.now() - homeFirstSeenAt >= 4000)) {
                hasAppliedInitialDefault = true;
            }
        }
        return true;
    }

    function extractHandleFromContainer(container) {
        if (!container) return null;
        const href = container.querySelector('a[href^="/"]')?.getAttribute("href");
        if (href) {
            const seg = href.split("/")[1];
            if (seg && seg !== "i" && seg !== "home" && seg !== "search") return seg;
        }
        const match = (container.textContent || "").match(HANDLE_FALLBACK_RE);
        return match ? match[1] : null;
    }

    function checkVerifiedBadges(scopeEl, fallbackBox) {
        for (const badge of scopeEl.querySelectorAll('[data-testid="icon-verified"]:not([data-tw-badge-checked])')) {
            const nameBox = badge.closest('[data-testid="User-Name"], [data-testid="UserName"], [data-testid="UserCell"]') || fallbackBox;
            const handle = extractHandleFromContainer(nameBox);
            const paid = handle ? window.__TW_CACHE__?.isPaidBlueOnly(handle) : null;
            if (paid !== null && paid !== undefined) {
                badge.dataset.twBadgeChecked = "true";
                if (paid) badge.setAttribute("data-tw-paid-blue", "true");
            }
        }
    }

    function processAnchor(a, unwrapTco) {
        if (unwrapTco && a.href.startsWith("https://t.co/") && !a.dataset.twUnwrapped) {
            const expanded = window.__TW_CACHE__?.getExpandedUrl(a.href);
            if (expanded) {
                a.href = expanded;
                a.dataset.twUnwrapped = "true";
            }
        }
        if (!a.dataset.twLinkBound && !a.href.startsWith("https://t.co/") && !EXTERNAL_SKIP_RE.test(a.href)) {
            a.dataset.twLinkBound = "true";
            bindLongPress(a, 520, () => window.TwitterBridge?.showLinkActions(a.href), true);
        }
    }

    function resolveVideoTweetId(article, hasVideo) {
        const quoteStatus = hasVideo.closest('[role="link"]')?.querySelector('a[href*="/status/"]')?.getAttribute("href")?.match(/\/status\/([0-9]+)/);
        if (quoteStatus) return quoteStatus[1];
        const links = article.querySelectorAll('a[href*="/status/"]');
        for (const l of links) {
            const m = l.getAttribute("href")?.match(/\/status\/([0-9]+)$/);
            if (m) return m[1];
        }
        return links[0]?.getAttribute("href")?.match(/\/status\/([0-9]+)/)?.[1] || location.pathname.match(/\/status\/([0-9]+)/)?.[1] || null;
    }

    function collectCandidateTweets(roots, fullScan) {
        if (fullScan) return document.querySelectorAll('article[data-testid="tweet"]');
        const set = new Set();
        for (const r of roots) {
            if (!r.isConnected) continue;
            const host = r.closest?.('article[data-testid="tweet"]');
            if (host) {
                if (!host.dataset.twEnhanced || r.matches?.('a, video, [role="group"], [data-testid="videoPlayer"], [data-testid="gifPlayer"], [data-testid="icon-verified"]') || r.querySelector?.('a[href^="http"], video, [role="group"], [data-testid="videoPlayer"], [data-testid="gifPlayer"], [data-testid="icon-verified"]')) {
                    set.add(host);
                }
                continue;
            }
            if (r.matches?.('article[data-testid="tweet"]')) { set.add(r); continue; }
            for (const a of (r.querySelectorAll?.('article[data-testid="tweet"]') || [])) set.add(a);
        }
        return set;
    }

    function enhanceTweetsAndProfiles(cfg, roots, fullScan) {
        for (const article of collectCandidateTweets(roots, fullScan)) {
            if (cfg.verifiedBadgeMode === "HIDE_PAID_BLUE") {
                checkVerifiedBadges(article, article.querySelector('[data-testid="User-Name"]'));
            }
            const actionGroup = window.__TW_SCREENSHOT__?.findOuterActionGroup?.(article) || article.querySelector('[role="group"]');
            const hasVideo = article.querySelector('video, [data-testid="videoPlayer"], [data-testid="gifPlayer"]');
            const existingDlBtn = article.querySelector(".tw-mod-dl-btn");
            const existingShotBtn = article.querySelector(".tw-mod-shot-btn");
            if (cfg.enableTweetScreenshot !== false && actionGroup && !existingShotBtn) {
                const shotBtn = createIconBtn("tw-mod-shot-btn", "Screenshot tweet", () => window.__TW_SCREENSHOT__?.request?.(article), CAMERA_SVG);
                if (existingDlBtn && existingDlBtn.parentElement === actionGroup) actionGroup.insertBefore(shotBtn, existingDlBtn);
                else actionGroup.appendChild(shotBtn);
            } else if (cfg.enableTweetScreenshot === false && existingShotBtn) existingShotBtn.remove();

            if (cfg.enableVideoDownloader && hasVideo && !existingDlBtn) {
                const tweetId = resolveVideoTweetId(article, hasVideo);
                if (tweetId && actionGroup) {
                    actionGroup.appendChild(createIconBtn("tw-mod-dl-btn", "Download video", () => {
                        const cached = window.__TW_CACHE__?.getVideoUrl(tweetId);
                        const videoSrc = article.querySelector("video")?.getAttribute("src");
                        const url = cached || (videoSrc && videoSrc.startsWith("https://") && !videoSrc.startsWith("blob:") ? videoSrc : null);
                        if (url) window.TwitterBridge?.downloadMedia(url, `twitter_${tweetId}.mp4`);
                        else window.TwitterBridge?.showToast("Video stream not cached yet—tap play once first");
                    }));
                }
            } else if (!cfg.enableVideoDownloader && existingDlBtn) existingDlBtn.remove();

            for (const a of article.querySelectorAll('a[href^="http"]:not([data-tw-link-bound])')) processAnchor(a, cfg.unwrapTcoLinks !== false);
            article.dataset.twEnhanced = "1";
        }

        if (cfg.verifiedBadgeMode === "HIDE_PAID_BLUE") {
            const badgeRoots = fullScan ? null : roots.filter((r) => r.getAttribute?.("data-testid") !== "tweet" && !r.closest?.('article[data-testid="tweet"]'));
            if (fullScan || badgeRoots.length > 0) {
                for (const box of queryWithinRoots(badgeRoots, fullScan, '[data-testid="UserName"], [data-testid="UserCell"]')) checkVerifiedBadges(box, box);
            }
        }
        if (!NON_PROFILE_PATH_RE.test(location.pathname)) {
            const profileRoots = fullScan ? null : roots.filter((r) => r.getAttribute?.("data-testid") !== "cellInnerDiv" && !r.closest?.('article[data-testid="tweet"]'));
            if (fullScan || profileRoots.length > 0) {
                for (const a of queryWithinRoots(profileRoots, fullScan, PROFILE_LINK_SELECTOR)) processAnchor(a, cfg.unwrapTcoLinks !== false);
            }
        }
    }

    const toOrigImageUrl = (src) => (!src || src.includes("name=orig"))
        ? src
        : (src.includes("name=") ? src.replace(/name=[^&]+/, "name=orig") : src + (src.includes("?") ? "&name=orig" : "?name=orig"));

    function upgradeLightboxImages(cfg) {
        const host = document.querySelector('[data-testid="swipeToDismiss"]')
            || (location.pathname.includes("/photo/") ? document.querySelector('[role="dialog"]') : null);
        if (!host) return;
        const imgs = host.querySelectorAll('img[src*="pbs.twimg.com/media"]');
        if (cfg.forceOrigQualityImages) {
            for (const img of imgs) {
                if (!img.dataset.twOrigUpgraded && !img.src.includes("name=orig")) {
                    const fallbackSrc = img.src;
                    img.dataset.twOrigUpgraded = "1";
                    img.addEventListener("error", () => { if (img.src !== fallbackSrc) img.src = fallbackSrc; }, { once: true });
                    img.src = toOrigImageUrl(fallbackSrc);
                }
            }
        }
        const existingDl = host.querySelector(".tw-mod-img-dl-btn");
        if (cfg.enableVideoDownloader && imgs.length > 0 && !existingDl) {
            host.appendChild(createIconBtn("tw-mod-img-dl-btn", "Save original image", () => {
                let bestImg = imgs[0], bestScore = -1;
                for (const c of host.querySelectorAll('img[src*="pbs.twimg.com/media"]')) {
                    const r = c.getBoundingClientRect();
                    const vis = Math.max(0, Math.min(r.right, window.innerWidth) - Math.max(r.left, 0));
                    if (vis > bestScore) { bestScore = vis; bestImg = c; }
                }
                const origUrl = toOrigImageUrl(bestImg?.src || "");
                if (origUrl) {
                    const mediaId = origUrl.match(/\/media\/([A-Za-z0-9_-]+)/)?.[1] || Date.now();
                    window.TwitterBridge?.downloadMedia(origUrl, `twitter_img_${mediaId}`);
                }
            }));
        } else if (!cfg.enableVideoDownloader && existingDl) {
            existingDl.remove();
        }
    }

    function clearVideoRecovery(v) {
        const st = videoRecoveryMap.get(v);
        if (!st) return;
        if (st.timer) clearTimeout(st.timer);
        if (st.waitTimer) clearTimeout(st.waitTimer);
        st.cleanup?.();
        videoRecoveryMap.delete(v);
    }

    function pickVisibleVideo(videos, requireVisible = false) {
        if (!videos || videos.length === 0) return null;
        if (!requireVisible && videos.length === 1) return videos[0];
        const vw = window.innerWidth || 0, vh = window.innerHeight || 0;
        let best = null, bestArea = 0;
        for (const v of videos) {
            const r = v.getBoundingClientRect();
            const area = Math.max(0, Math.min(r.right, vw) - Math.max(r.left, 0)) * Math.max(0, Math.min(r.bottom, vh) - Math.max(r.top, 0));
            if (area > bestArea) { bestArea = area; best = v; }
        }
        return best;
    }

    function findActiveVideo(btn) {
        const tweet = btn.closest('article[data-testid="tweet"]');
        if (tweet) {
            const scope = btn.closest('[data-testid="videoComponent"], [data-testid="videoPlayer"], [data-testid="gifPlayer"]') || tweet;
            return pickVisibleVideo(scope.querySelectorAll("video"));
        }
        const host = btn.closest(VIDEO_HOST_SEL);
        if (host) { const hit = pickVisibleVideo(host.querySelectorAll("video")); if (hit) return hit; }
        for (let p = btn.parentElement, h = 0; p && h < 6 && p !== document.body; p = p.parentElement, h++) {
            const vs = p.querySelectorAll?.("video");
            if (vs?.length === 1) return vs[0];
        }
        return pickVisibleVideo(document.querySelectorAll("video"), true);
    }

    function armSeekedPlay(v, fromTap) {
        const cancel = () => { clearTimeout(t); v.removeEventListener("seeked", onSeeked); v.removeEventListener("pause", onPause); v.removeEventListener("ended", cancel); v.removeEventListener("emptied", cancel); };
        const onPause = () => { if (!fromTap) cancel(); };
        const onSeeked = () => { cancel(); if (v.isConnected && !v.ended && (!getCfg().disableVideoAutoplay || v.dataset.twUserPlayed)) try { v.play()?.catch?.(() => {}); } catch (_) {} };
        const t = setTimeout(cancel, 1500);
        v.addEventListener("seeked", onSeeked, { once: true }); v.addEventListener("pause", onPause, { once: true });
        v.addEventListener("ended", cancel, { once: true }); v.addEventListener("emptied", cancel, { once: true });
    }

    function computeBufferedNudge(v, tries) {
        const b = v.buffered;
        if (!b || b.length === 0) return null;
        const cur = v.currentTime || 0, dur = v.duration, shortClip = Number.isFinite(dur) && dur < 3;
        let rs = b.start(0), re = b.end(0);
        for (let i = 0; i < b.length; i++) {
            const s = b.start(i), e = b.end(i);
            if ((cur >= s - 0.05 && cur < e - 0.08) || (s > cur && e > s + 0.08)) { rs = s; re = e; break; }
        }
        let maxSafe = re - 0.05;
        if (Number.isFinite(dur) && dur > 0.4) maxSafe = Math.min(maxSafe, dur - 0.2);
        if (maxSafe <= cur + 0.02) return null;
        if (cur < rs - 0.01) return Math.min(rs + 0.08, maxSafe);
        const nudge = tries === 0 ? (shortClip ? 0.25 : 0.5) : (shortClip ? 0.6 : 1.2);
        const target = Math.min(Math.max(rs + 0.05, cur + nudge), maxSafe);
        return target > cur + 0.02 ? target : null;
    }

    function scheduleVideoRecovery(v, fromPlayTap) {
        if (!v || !v.isConnected || v.ended || (getCfg().disableVideoAutoplay && !v.dataset.twUserPlayed)) return;
        if (!fromPlayTap && videoRecoveryMap.get(v)?.fromPlayTap) return;
        clearVideoRecovery(v);
        const src = v.currentSrc || v.getAttribute("src") || "";
        if (v.dataset.twRecoverSrc !== src) { v.dataset.twRecoverSrc = src; v.dataset.twRecoverTries = "0"; }
        if (fromPlayTap) v.dataset.twRecoverTries = "0";
        if (Number(v.dataset.twRecoverTries || 0) >= 2) return;
        const startTime = v.currentTime || 0, st = { fromPlayTap, timer: 0, waitTimer: 0, cleanup: null };
        const isStalled = () => v.isConnected && !v.ended && (fromPlayTap || !v.paused) && Math.abs((v.currentTime || 0) - startTime) < 0.02;
        const attemptNudge = () => {
            const tries = Number(v.dataset.twRecoverTries || 0);
            if (!isStalled() || tries >= 2) { clearVideoRecovery(v); return; }
            const target = computeBufferedNudge(v, tries);
            v.dataset.twRecoverTries = String(tries + 1);
            clearVideoRecovery(v);
            if (target !== null) { armSeekedPlay(v, fromPlayTap); try { v.currentTime = target; } catch (_) {} }
            try { v.play()?.catch?.(() => {}); } catch (_) {}
            if (tries === 0 && target !== null) scheduleVideoRecovery(v, false);
        };
        st.timer = setTimeout(() => {
            st.timer = 0;
            if (!isStalled()) { clearVideoRecovery(v); return; }
            if (v.buffered && v.buffered.length > 0) { attemptNudge(); return; }
            const evs = ["loadeddata", "canplay", "progress"];
            const onReady = () => {
                if (!v.buffered || v.buffered.length === 0) return;
                st.cleanup?.(); st.cleanup = null;
                if (st.waitTimer) { clearTimeout(st.waitTimer); st.waitTimer = 0; }
                st.timer = setTimeout(() => { st.timer = 0; attemptNudge(); }, 220);
            };
            for (const ev of evs) v.addEventListener(ev, onReady);
            st.cleanup = () => { for (const ev of evs) v.removeEventListener(ev, onReady); };
            st.waitTimer = setTimeout(() => clearVideoRecovery(v), 3500);
        }, fromPlayTap ? 180 : 280);
        videoRecoveryMap.set(v, st);
    }

    const matchPlayBtn = (e) => {
        const btn = e.isTrusted ? e.target?.closest?.('button, [role="button"]') : null;
        if (!btn) return null;
        const label = (btn.getAttribute("aria-label") || "").trim();
        return (PLAY_BTN_LABEL_RE.test(label) || btn.getAttribute("data-testid") === "playButton") ? btn : null;
    };
    document.addEventListener("pointerdown", (e) => { const b = matchPlayBtn(e); const v = b && findActiveVideo(b); if (v) v.dataset.twUserPlayed = "true"; }, { passive: true, capture: true });
    document.addEventListener("click", (e) => { const b = matchPlayBtn(e); const v = b && findActiveVideo(b); if (v) { v.dataset.twUserPlayed = "true"; scheduleVideoRecovery(v, true); } }, { passive: true, capture: true });

    function enforceVideoAutoplayPause(cfg, roots, fullScan) {
        const blockAutoplay = Boolean(cfg.disableVideoAutoplay);
        for (const v of queryWithinRoots(roots, fullScan, "video")) {
            if (!v.dataset.twPlayGuarded) {
                v.dataset.twPlayGuarded = "true";
                v.addEventListener("play", () => scheduleVideoRecovery(v, false));
                v.addEventListener("waiting", () => { if (!v.paused && (v.currentTime || 0) < 1.5) scheduleVideoRecovery(v, false); });
                v.addEventListener("pause", () => { if (!videoRecoveryMap.get(v)?.fromPlayTap) clearVideoRecovery(v); });
                for (const ev of ["ended", "emptied"]) v.addEventListener(ev, () => clearVideoRecovery(v));
                if (!v.paused && (v.currentTime || 0) < 1.5) scheduleVideoRecovery(v, false);
            }
            if (!blockAutoplay) continue;
            if (!v.dataset.twAutoplayGuarded) {
                v.dataset.twAutoplayGuarded = "true";
                v.autoplay = false;
                const player = v.closest(VIDEO_HOST_SEL) || v;
                player.addEventListener("pointerdown", () => { v.dataset.twUserPlayed = "true"; }, { passive: true, capture: true });
                v.addEventListener("play", () => { if (getCfg().disableVideoAutoplay && !v.dataset.twUserPlayed) v.pause(); });
            }
            if (!v.dataset.twUserPlayed && !v.paused) v.pause();
        }
    }

    window.__TW_FEATURES__ = {
        queryWithinRoots,
        onConfigChanged(cfg) {
            const nextDefault = String(cfg?.defaultHomeFeed || "For you").trim().toLowerCase();
            if (lastDefaultHomeFeed !== null && nextDefault !== lastDefaultHomeFeed) {
                hasAppliedInitialDefault = false;
                userPickedTabOnSession = false;
                homeFirstSeenAt = Date.now();
            }
            lastDefaultHomeFeed = nextDefault;
        },
        handleHomeTabs,
        enhanceTweetsAndProfiles,
        upgradeLightboxImages,
        enforceVideoAutoplayPause
    };
})();
