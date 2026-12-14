import react, { reactCompilerPreset } from '@vitejs/plugin-react'
import babel from '@rolldown/plugin-babel'
import tailwindcss from '@tailwindcss/vite'
import { loadEnv } from 'vite'
import { defineConfig } from 'vitest/config'

// https://vite.dev/config/
export default defineConfig(({ mode }) => {
  // DEV_API_PROXY_TARGET has no VITE_ prefix on purpose: it is read here, by the dev server, and never reaches the
  // browser bundle. Set it to run the app on localhost against another server such as staging. The browser then talks
  // only to localhost, so the sign-in cookie counts as first-party and works.
  const proxyTarget = loadEnv(mode, process.cwd(), '').DEV_API_PROXY_TARGET?.trim()

  return {
    plugins: [react(), babel({ presets: [reactCompilerPreset()] }), tailwindcss()],
    server: proxyTarget
      ? { proxy: { '/api': { target: proxyTarget, changeOrigin: true, secure: true } } }
      : undefined,
    test: {
      environment: 'node',
      include: ['src/**/*.test.ts'],
    },
  }
})
