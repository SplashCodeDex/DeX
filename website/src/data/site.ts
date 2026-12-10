import fs from 'node:fs';

const basePrefix = import.meta.env.BASE_URL.replace(/\/+$/, '');

/** Prefix an app-root path (e.g. '/download', '/assets/...') with Astro's configured base path. */
export function withBase(path: string): string {
  const normalized = path.startsWith('/') ? path : `/${path}`;
  return `${basePrefix}${normalized}`;
}

function readDesktopVersion(): string {
  try {
    const gradleFile = new URL('../../../composeApp/build.gradle.kts', import.meta.url);
    const content = fs.readFileSync(gradleFile, 'utf8');
    const match = content.match(/val\s+dexVersionName\s*=\s*"([^"]+)"/);
    if (match?.[1]) return match[1];
  } catch {
    // Fallback when website/ is built outside the monorepo tree.
  }
  return '1.0.0';
}

interface DesktopPlatform {
  readonly id: string;
  readonly name: string;
  readonly requirement: string;
  readonly available: boolean;
  readonly icon: string;
}

interface MobilePlatform {
  readonly id: string;
  readonly name: string;
  readonly requirement: string;
  readonly icon: string;
  readonly iconDark?: string;
  readonly badge: string;
  readonly badgeAlt: string;
  readonly available: boolean;
}

export const site = {
  name: 'DeX',
  studio: 'Dex Studios',
  description:
    'DeX connects Windows, macOS, and Android with fast local Wi-Fi transfers, two-way clipboard sync, live Camera Roll, Handoff, phone notifications, and media controls — local-first and end-to-end encrypted.',
  /** Staging flag: flip to true (and update public/robots.txt) when public launch goes live. */
  indexingEnabled: false as boolean,
  homePage: withBase('/'),
  downloadPage: withBase('/download/'),
  pricingPage: withBase('/pricing/'),
  latestVersion: readDesktopVersion(),
  receivedFolder: '~/Downloads/DeX',
  /**
   * Release targets. Buttons never show the host name in the UI; swap these
   * to direct CDN/store URLs when distribution moves off release staging.
   */
  releaseUrl: 'https://github.com/SplashCodeDex/DeX/releases/latest',
  desktop: [
    // Flip available -> true once the first new Compose+Rust desktop release tag supersedes legacy v1.6.5.
    { id: 'windows', name: 'Windows', requirement: 'Windows 10+', available: false, icon: withBase('/assets/platform/win.png') },
    { id: 'macos', name: 'macOS', requirement: 'macOS 12+', available: false, icon: withBase('/assets/platform/mac.png') },
    { id: 'linux', name: 'Linux', requirement: 'Planned', available: false, icon: withBase('/assets/platform/linux.png') },
  ] satisfies readonly DesktopPlatform[],
  mobile: [
    {
      id: 'android',
      name: 'Android',
      requirement: 'Companion app · Play Store safe',
      icon: withBase('/assets/platform/android.png'),
      badge: withBase('/assets/stores/googleplaystore.svg'),
      badgeAlt: 'Get it on Google Play',
      available: false,
    },
    {
      id: 'ios',
      name: 'iPhone & iPad',
      requirement: 'Planned companion app',
      icon: withBase('/assets/platform/apple.png'),
      iconDark: withBase('/assets/platform/apple-white.png'),
      badge: withBase('/assets/stores/appstore.svg'),
      badgeAlt: 'Download on the App Store',
      available: false,
    },
  ] satisfies readonly MobilePlatform[],
  pricing: {
    free: {
      price: '$0',
      period: 'forever',
      features: [
        'Full-speed local Wi-Fi transfers & LocalSend v2 interop',
        'QR code & 6-digit PIN pairing — no account required',
        'Two-way text & image clipboard sync with password/2FA privacy guard, app exclusions & local history',
        'Local Wi-Fi Offline Send Queue when devices sleep',
        'Handoff for webpages, maps, and videos at the exact timestamp',
        'Phone notifications on PC with two-way dismiss & inline chat replies',
        'Two-way Now Playing media controls (play, pause, seek, volume)',
        'View-only Phone-to-PC screen mirroring with audio, screenshots & MP4 recording',
        'Two-way low-battery & unplug-target alerts',
        'PC Camera Roll viewing, local Timeline & 1-click Connection Doctor',
      ],
    },
    pro: {
      name: 'Pro',
      price: '$29',
      period: 'one-time',
      badge: 'Most popular',
      cta: 'Get Pro',
      features: [
        'Everything in Free',
        'Cross-network NAT punch & end-to-end encrypted Internet Relay transfers',
        'Auto Photo Backup into organized Year/Month folders on your PC',
        'Unlimited searchable Clipboard History & pinned clips',
        'Offline Send Queue delivered across the internet when devices reconnect',
        'Play on Phone — continue PC videos on your phone from the current timestamp',
        'Walk-away notification hiding via desk proximity detection',
        'Unlimited Multi-Device parity — PC-to-PC plus all your phones & tablets',
        'One-time purchase with lifetime updates',
      ],
    },
  },
} as const;
