import { defineConfig } from 'vite-plus'

export default defineConfig({
  // `vp pack` at the root builds the one library in the workspace; the site in apps/web is
  // built by Astro through `vp run build`.
  defaultPackage: { pack: './packages/trip-map' },
  staged: {
    '*': 'vp check --fix',
    // Kotlin has no formatter here (Android Studio formats it), only ktlint removing unused imports.
    'apps/android/**/*.{kt,kts}': 'sh apps/android/scripts/remove-unused-imports.sh',
  },
  fmt: {
    // data/ is written by data:export and the scripts in their own canonical JSON, as is
    // the tests' made-up copy of it,
    // apps/web/src/data/boundaries and apps/api/src/metro by their scripts, kept on one line,
    // the Android app under apps/android is formatted by Android Studio, and
    // .claude/worktrees holds other checkouts of the repository.
    ignorePatterns: [
      'data/**',
      'packages/data-spec/test/fixtures/data/**',
      'apps/web/src/data/boundaries/**',
      'apps/api/src/metro/**',
      'apps/android/**',
      '.claude/**',
    ],
    singleQuote: true,
    semi: false,
  },
  test: {
    // .claude/worktrees holds other checkouts of the repository, each with its own tests.
    exclude: ['**/node_modules/**', '**/.git/**', '.claude/**'],
  },
  lint: {
    jsPlugins: [{ name: 'vite-plus', specifier: 'vite-plus/oxlint-plugin' }],
    rules: { 'vite-plus/prefer-vite-plus-imports': 'error' },
    options: { typeAware: true, typeCheck: true },
  },
})
