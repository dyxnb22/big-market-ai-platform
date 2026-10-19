import js from '@eslint/js';
import globals from 'globals';

// big-market-web 是无模块系统的页面脚本：跨文件通过 <script> 全局共享函数，
// 因此“定义方”文件需要关闭 no-redeclare/no-unused-vars，“消费方”依赖下面的
// globals 清单。第三方 vendor（DOMPurify、marked）由页面 <script> 引入。
const sharedGlobals = {
  CONFIG: 'readonly',
  API_BASE: 'readonly',
  readAuth: 'readonly',
  saveAuth: 'readonly',
  clearAuth: 'readonly',
  createChatRequestId: 'readonly',
  apiRequest: 'readonly',
  toast: 'readonly',
  esc: 'readonly',
  LoginCommon: 'readonly',
  ConsoleUI: 'readonly',
  AccountSettings: 'readonly',
  UsageBills: 'readonly',
  ActivityPools: 'readonly',
  RewardTasks: 'readonly',
  SignInHistory: 'readonly',
  safeRequest: 'readonly',
  DOMPurify: 'readonly',
  marked: 'readonly',
};

export default [
  js.configs.recommended,
  {
    files: ['big-market-web/**/*.js'],
    languageOptions: {
      ecmaVersion: 2022,
      sourceType: 'script',
      globals: { ...globals.browser, ...sharedGlobals },
    },
    rules: {
      // 学习项目前端为 vanilla JS 风格，不做风格级约束
      'no-var': 'off',
      'prefer-const': 'off',
      'no-empty': ['error', { allowEmptyCatch: true }],
    },
  },
  {
    // 这些文件是对外提供全局函数/常量的“定义方”
    files: ['big-market-web/api-client.js', 'big-market-web/config.js', 'big-market-web/admin.js'],
    rules: {
      'no-redeclare': 'off',
      'no-unused-vars': 'off',
    },
  },
  {
    ignores: ['node_modules/**', 'dist/**', 'target/**', 'output/**', 'tmp/**', 'big-market-web/public/vendor/**', '**/vendor/**'],
  },
];
