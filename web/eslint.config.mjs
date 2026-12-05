import js from '@eslint/js';
import ts from 'typescript-eslint';

export default [
  { ignores: ['target/**', 'src/api/app-api.d.ts'] },
  js.configs.recommended,
  ...ts.configs.recommended,
  { files: ['scripts/*.mjs'], languageOptions: { globals: { process: 'readonly', URL: 'readonly', console: 'readonly' } } },
];
