export function enhancePage(): void {
  bindThemeToggles();
  bindMobileMenus();
  initStickyCta();
  initReveals();
  initParallax();
}

function bindThemeToggles(): void {
  document.querySelectorAll<HTMLElement>('[data-theme-toggle]').forEach((button) => {
    if (button.dataset.themeBound === 'true') return;
    button.dataset.themeBound = 'true';
    button.addEventListener('click', () => {
      const next = document.documentElement.classList.contains('dark') ? 'light' : 'dark';
      localStorage.setItem('DeX-theme', next);
      document.documentElement.classList.toggle('dark', next === 'dark');
    });
  });
}

function bindMobileMenus(): void {
  const toggles = document.querySelectorAll<HTMLButtonElement>('[data-mobile-menu-toggle]');
  if (toggles.length === 0) return;

  const setOpen = (button: HTMLButtonElement, panel: HTMLElement, open: boolean): void => {
    button.setAttribute('aria-expanded', String(open));
    panel.classList.toggle('hidden', !open);
  };

  toggles.forEach((button) => {
    if (button.dataset.menuBound === 'true') return;
    const panelId = button.getAttribute('aria-controls');
    if (!panelId) return;
    const panel = document.getElementById(panelId);
    if (!panel) return;

    button.dataset.menuBound = 'true';
    button.addEventListener('click', (event) => {
      event.stopPropagation();
      const open = button.getAttribute('aria-expanded') !== 'true';
      setOpen(button, panel, open);
    });

    panel.querySelectorAll('a').forEach((link) => {
      link.addEventListener('click', () => setOpen(button, panel, false));
    });

    document.addEventListener('click', (event) => {
      if (button.getAttribute('aria-expanded') !== 'true') return;
      const target = event.target as Node | null;
      if (target && !panel.contains(target) && !button.contains(target)) {
        setOpen(button, panel, false);
      }
    });

    document.addEventListener('keydown', (event) => {
      if (event.key === 'Escape' && button.getAttribute('aria-expanded') === 'true') {
        setOpen(button, panel, false);
        button.focus();
      }
    });
  });
}

function initStickyCta(): void {
  const stickyCta = document.getElementById('sticky-cta');
  if (!stickyCta) return;
  function updateStickyCta(): void {
    const visible = window.scrollY > 600;
    stickyCta!.classList.toggle('is-visible', visible);
    if (!visible) {
      const toggle = stickyCta!.querySelector<HTMLButtonElement>('[data-mobile-menu-toggle]');
      const panelId = toggle?.getAttribute('aria-controls');
      const panel = panelId ? document.getElementById(panelId) : null;
      if (toggle && panel) {
        toggle.setAttribute('aria-expanded', 'false');
        panel.classList.add('hidden');
      }
    }
  }
  updateStickyCta();
  window.addEventListener('scroll', updateStickyCta, { passive: true });
}

function initReveals(): void {
  const revealTargets = document.querySelectorAll<HTMLElement>('.landing-reveal');
  if (window.matchMedia('(prefers-reduced-motion: reduce)').matches) {
    revealTargets.forEach((el) => el.classList.add('is-visible'));
    return;
  }
  const revealObserver = new IntersectionObserver(
    (entries) => {
      entries.forEach((entry) => {
        if (entry.isIntersecting) {
          entry.target.classList.add('is-visible');
          revealObserver.unobserve(entry.target);
        }
      });
    },
    { rootMargin: '0px 0px -100px 0px' }
  );
  revealTargets.forEach((el) => revealObserver.observe(el));
}

function initParallax(): void {
  const parallaxTiles = document.querySelectorAll<HTMLElement>('[data-parallax]');
  if (window.matchMedia('(prefers-reduced-motion: reduce)').matches || parallaxTiles.length === 0) {
    return;
  }
  const speeds: Record<string, number> = { slow: 25, medium: 50, fast: 100 };
  const state = Array.from(parallaxTiles).map((tile) => ({
    tile,
    section: tile.closest('section'),
    speed: speeds[tile.dataset.parallax ?? 'medium'] ?? 50,
    current: 0,
    lastRendered: Number.NaN,
  }));

  state.forEach(({ tile }) => {
    tile.style.willChange = 'transform';
  });

  let rafId = 0;

  const tick = (): void => {
    rafId = 0;
    let needsMoreFrames = false;

    for (const item of state) {
      if (!item.section) continue;
      const rect = item.section.getBoundingClientRect();
      if (rect.bottom < -200 || rect.top > window.innerHeight + 200) continue;
      const total = rect.height + window.innerHeight;
      const progress = Math.min(1, Math.max(0, (window.innerHeight - rect.top) / total));
      const target = item.speed - progress * item.speed * 2;
      item.current += (target - item.current) * 0.12;
      if (Math.abs(target - item.current) < 0.05) {
        item.current = target;
      } else {
        needsMoreFrames = true;
      }
      const rounded = Math.round(item.current * 100) / 100;
      if (rounded !== item.lastRendered) {
        item.lastRendered = rounded;
        item.tile.style.transform = `translateY(${rounded.toFixed(2)}px)`;
      }
    }

    if (needsMoreFrames) {
      rafId = requestAnimationFrame(tick);
    }
  };

  const scheduleTick = (): void => {
    if (rafId === 0) {
      rafId = requestAnimationFrame(tick);
    }
  };

  scheduleTick();
  window.addEventListener('scroll', scheduleTick, { passive: true });
  window.addEventListener('resize', scheduleTick, { passive: true });
}
