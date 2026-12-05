(() => {
  const RELEASE_API_URL = "https://api.github.com/repos/2738720/VaultShot/releases/latest";
  const RELEASE_FALLBACK_URL = "https://github.com/2738720/VaultShot/releases/latest";

  function initMobileNav() {
    const toggle = document.getElementById("nav-toggle");
    const menu = document.getElementById("mobile-menu");
    if (!toggle || !menu) return;

    const closeMenu = () => {
      menu.hidden = true;
      toggle.setAttribute("aria-expanded", "false");
    };

    toggle.addEventListener("click", () => {
      const nextOpen = menu.hidden;
      menu.hidden = !nextOpen;
      toggle.setAttribute("aria-expanded", String(nextOpen));
    });

    menu.querySelectorAll("a").forEach((link) => {
      link.addEventListener("click", closeMenu);
    });
  }

  function formatBytesToMB(bytes) {
    if (typeof bytes !== "number" || !Number.isFinite(bytes) || bytes <= 0) {
      return null;
    }
    return `${(bytes / (1024 * 1024)).toFixed(1)} MB`;
  }

  function formatReleaseDate(isoString) {
    if (!isoString) return null;
    const date = new Date(isoString);
    if (Number.isNaN(date.getTime())) return null;
    return new Intl.DateTimeFormat("en-US", {
      year: "numeric",
      month: "short",
      day: "numeric",
    }).format(date);
  }

  function selectApkAssets(assets) {
    if (!Array.isArray(assets)) return { primary: null, secondary: null };
    const apks = assets.filter(
      (asset) =>
        asset &&
        typeof asset.name === "string" &&
        asset.name.toLowerCase().endsWith(".apk") &&
        typeof asset.browser_download_url === "string"
    );
    if (apks.length === 0) return { primary: null, secondary: null };

    const primary =
      apks.find((a) => /arm64/i.test(a.name)) ||
      apks.find((a) => /universal/i.test(a.name)) ||
      apks[0];

    const secondary = apks.find((a) => a !== primary) || null;
    return { primary, secondary };
  }

  function appendFormattedInline(parent, text) {
    const tokenPattern = /(`[^`]+`|\*\*[^*]+\*\*)/g;
    let lastIndex = 0;
    let match;

    while ((match = tokenPattern.exec(text)) !== null) {
      if (match.index > lastIndex) {
        parent.appendChild(document.createTextNode(text.slice(lastIndex, match.index)));
      }
      const token = match[0];
      if (token.startsWith("`") && token.endsWith("`")) {
        const code = document.createElement("code");
        code.className = "inline-code";
        code.textContent = token.slice(1, -1);
        parent.appendChild(code);
      } else if (token.startsWith("**") && token.endsWith("**")) {
        const strong = document.createElement("strong");
        strong.textContent = token.slice(2, -2);
        parent.appendChild(strong);
      }
      lastIndex = tokenPattern.lastIndex;
    }

    if (lastIndex < text.length) {
      parent.appendChild(document.createTextNode(text.slice(lastIndex)));
    }
  }

  function renderMarkdownNotes(container, markdown) {
    container.textContent = "";
    const trimmed = typeof markdown === "string" ? markdown.trim() : "";
    if (!trimmed) {
      const emptyMsg = document.createElement("p");
      emptyMsg.textContent = "No release notes were published for this build.";
      container.appendChild(emptyMsg);
      return;
    }

    const lines = trimmed.split(/\r?\n/);
    let currentList = null;

    const flushList = () => {
      if (currentList) {
        container.appendChild(currentList);
        currentList = null;
      }
    };

    for (const rawLine of lines) {
      const line = rawLine.trim();
      if (!line) {
        flushList();
        continue;
      }

      const headingMatch = line.match(/^#{1,4}\s+(.+)$/);
      if (headingMatch) {
        flushList();
        const heading = document.createElement("h4");
        appendFormattedInline(heading, headingMatch[1]);
        container.appendChild(heading);
        continue;
      }

      const listMatch = line.match(/^[-*]\s+(.+)$/);
      if (listMatch) {
        if (!currentList) {
          currentList = document.createElement("ul");
        }
        const item = document.createElement("li");
        appendFormattedInline(item, listMatch[1]);
        currentList.appendChild(item);
        continue;
      }

      flushList();
      const paragraph = document.createElement("p");
      appendFormattedInline(paragraph, line);
      container.appendChild(paragraph);
    }

    flushList();
  }

  function applyFallbackState(reasonText) {
    const readout = document.getElementById("hero-release-readout");
    const notesBody = document.getElementById("release-notes-body");
    const notesStatus = document.getElementById("release-notes-status");

    if (readout) {
      readout.textContent = "Download the latest APK directly from GitHub Releases.";
    }
    if (notesStatus) {
      notesStatus.textContent = "GitHub";
    }
    if (notesBody) {
      notesBody.textContent = "";
      const p = document.createElement("p");
      p.textContent = `${reasonText} `;
      const link = document.createElement("a");
      link.href = RELEASE_FALLBACK_URL;
      link.target = "_blank";
      link.rel = "noopener noreferrer";
      link.className = "text-link";
      link.textContent = "View release notes on GitHub";
      p.appendChild(link);
      p.appendChild(document.createTextNode("."));
      notesBody.appendChild(p);
    }
  }

  function applyReleaseData(release) {
    const tag = release.tag_name || "latest";
    const title = release.name || `VaultShot ${tag}`;
    const published = formatReleaseDate(release.published_at);
    const releasePageUrl = release.html_url || RELEASE_FALLBACK_URL;
    const { primary, secondary } = selectApkAssets(release.assets);

    const downloadUrl = primary ? primary.browser_download_url : releasePageUrl;
    const sizeText = primary ? formatBytesToMB(primary.size) : null;
    const archLabel = primary && /arm64/i.test(primary.name) ? "arm64" : "APK";

    const navBtn = document.getElementById("nav-download-btn");
    const heroBtn = document.getElementById("hero-download-btn");
    const releaseBtn = document.getElementById("release-download-btn");
    [navBtn, heroBtn, releaseBtn].forEach((btn) => {
      if (btn) btn.href = downloadUrl;
    });

    const heroBadge = document.getElementById("hero-version-badge");
    if (heroBadge) heroBadge.textContent = tag;

    const heroReadout = document.getElementById("hero-release-readout");
    if (heroReadout) {
      const parts = [tag];
      if (primary) parts.push(archLabel);
      if (sizeText) parts.push(sizeText);
      if (published) parts.push(`Released ${published}`);
      heroReadout.textContent = parts.join(" · ");
    }

    const releaseVersion = document.getElementById("release-version");
    const releaseTag = document.getElementById("release-tag");
    const releaseAssetName = document.getElementById("release-asset-name");
    const releaseSize = document.getElementById("release-size");
    const releaseDate = document.getElementById("release-date");
    const releaseFallback = document.getElementById("release-fallback-link");
    const secondaryLink = document.getElementById("release-secondary-apk");
    const notesStatus = document.getElementById("release-notes-status");
    const notesBody = document.getElementById("release-notes-body");

    if (releaseVersion) releaseVersion.textContent = title;
    if (releaseTag) releaseTag.textContent = tag;
    if (releaseAssetName) {
      releaseAssetName.textContent = primary ? primary.name : "GitHub Releases (.apk)";
    }
    if (releaseSize) releaseSize.textContent = sizeText || "See GitHub";
    if (releaseDate) releaseDate.textContent = published || "Latest build";
    if (releaseFallback) releaseFallback.href = releasePageUrl;
    if (notesStatus) notesStatus.textContent = tag;

    if (secondaryLink && secondary) {
      const secSize = formatBytesToMB(secondary.size);
      secondaryLink.href = secondary.browser_download_url;
      secondaryLink.textContent = secSize
        ? `Alternative build: ${secondary.name} (${secSize})`
        : `Alternative build: ${secondary.name}`;
      secondaryLink.hidden = false;
    }

    if (notesBody) {
      renderMarkdownNotes(notesBody, release.body);
    }
  }

  async function loadLatestRelease() {
    const controller = new AbortController();
    const timeoutId = window.setTimeout(() => controller.abort(), 6000);

    try {
      const response = await fetch(RELEASE_API_URL, {
        headers: { Accept: "application/vnd.github+json" },
        signal: controller.signal,
      });

      if (!response.ok) {
        throw new Error(`GitHub API responded with ${response.status}`);
      }

      const data = await response.json();
      applyReleaseData(data);
    } catch (_err) {
      applyFallbackState("Could not load live release notes from the GitHub API.");
    } finally {
      window.clearTimeout(timeoutId);
    }
  }

  document.addEventListener("DOMContentLoaded", () => {
    initMobileNav();
    loadLatestRelease();
  });
})();
