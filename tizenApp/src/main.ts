import { applyTheme } from './core/theme';
import { loadSettings } from './storage';
import { AppController } from './ui/appController';

(function boot() {
  applyTheme(loadSettings().themeId);
  const root = document.getElementById('app');
  if (!root) return;
  const controller = new AppController(root);
  controller.start();
})();
