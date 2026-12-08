import { defineConfig } from 'astro/config';
import tailwindcss from '@tailwindcss/vite';

const site = process.env.SITE_URL?.trim() || undefined;
const base = process.env.BASE_PATH?.trim() || undefined;

export default defineConfig({
  ...(site ? { site } : {}),
  ...(base ? { base } : {}),
  vite: {
    plugins: [tailwindcss()],
  },
});
