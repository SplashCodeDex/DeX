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
    'DeX moves files straight between your devices over Wi-Fi. No cables, no accounts — scan once and send.',
  /** Flip to true (and update public/robots.txt) once placeholder Lorem ipsum copy is replaced. */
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
    { id: 'linux', name: 'Linux', requirement: 'Coming soon', available: false, icon: withBase('/assets/platform/linux.png') },
  ] satisfies readonly DesktopPlatform[],
  mobile: [
    {
      id: 'ios',
      name: 'iPhone & iPad',
      requirement: 'Companion app',
      icon: withBase('/assets/platform/apple.png'),
      iconDark: withBase('/assets/platform/apple-white.png'),
      badge: withBase('/assets/stores/appstore.svg'),
      badgeAlt: 'Download on the App Store',
      available: false,
    },
    {
      id: 'android',
      name: 'Android',
      requirement: 'Companion app',
      icon: withBase('/assets/platform/android.png'),
      badge: withBase('/assets/stores/googleplaystore.svg'),
      badgeAlt: 'Get it on Google Play',
      available: false,
    },
  ] satisfies readonly MobilePlatform[],
  pricing: {
    free: {
      price: '$0',
      period: 'forever',
      features: [
        'Device-to-device transfers on the same Wi-Fi',
        'Connect by scanning a code',
        'Copy on one device, paste on another',
        'Browse folders on either device before sending',
        'Windows and macOS (mobile apps coming soon)',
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
        'Send anywhere, even across the internet',
        'Still works on strict hotel and office networks',
        'Keep every phone and computer connected',
        'Priority support',
        'Lifetime updates',
      ],
    },
  },
} as const;
