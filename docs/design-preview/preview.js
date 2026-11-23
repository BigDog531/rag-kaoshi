(function () {
  'use strict';

  var body = document.body;
  var variants = ['a', 'b', 'c'];
  var screens = ['login', 'chat', 'upload', 'quiz', 'usage'];
  var screenLabels = {
    login: '登录',
    chat: '问答',
    upload: '资料',
    quiz: '刷题',
    usage: '用量'
  };
  var variantLabels = {
    a: 'A · 窗口侧栏',
    b: 'B · 极简单列',
    c: 'C · 深色专注'
  };

  var params = new URLSearchParams(window.location.search);
  var variant = variants.indexOf(params.get('variant')) >= 0 ? params.get('variant') : 'a';
  var screen = screens.indexOf(params.get('screen')) >= 0 ? params.get('screen') : 'login';

  var toast = document.getElementById('toast');
  var toastTimer = null;

  function showToast(message) {
    if (!toast) return;
    toast.textContent = message;
    toast.classList.add('show');
    window.clearTimeout(toastTimer);
    toastTimer = window.setTimeout(function () {
      toast.classList.remove('show');
    }, 1800);
  }

  function sync() {
    body.setAttribute('data-variant', variant);
    body.setAttribute('data-screen', screen);

    document.querySelectorAll('.preview-bar [data-variant]').forEach(function (button) {
      button.classList.toggle('active', button.getAttribute('data-variant') === variant);
    });

    document.querySelectorAll('.screen-tab').forEach(function (button) {
      button.classList.toggle('active', button.getAttribute('data-screen-target') === screen);
    });

    document.querySelectorAll('[data-nav-screen]').forEach(function (item) {
      item.classList.toggle('active', item.getAttribute('data-nav-screen') === screen);
    });

    document.querySelectorAll('[data-mobile-title]').forEach(function (label) {
      label.textContent = screenLabels[screen];
    });

    document.title = screenLabels[screen] + ' · ' + variantLabels[variant] + ' · UI 方案预览';

    var url = new URL(window.location.href);
    url.searchParams.set('variant', variant);
    url.searchParams.set('screen', screen);
    window.history.replaceState(null, '', url);
  }

  function setVariant(nextVariant) {
    variant = nextVariant;
    screen = screen === 'login' && variant !== 'a' ? 'login' : screen;
    sync();
    var content = document.querySelector('.content');
    if (content) content.scrollTop = 0;
  }

  function setScreen(nextScreen) {
    screen = nextScreen;
    sync();
    var content = document.querySelector('.content');
    if (content) content.scrollTop = 0;
  }

  document.querySelectorAll('.preview-bar [data-variant]').forEach(function (button) {
    button.addEventListener('click', function () {
      setVariant(button.getAttribute('data-variant'));
    });
  });

  document.querySelectorAll('[data-screen-target]').forEach(function (button) {
    button.addEventListener('click', function () {
      setScreen(button.getAttribute('data-screen-target'));
    });
  });

  document.querySelectorAll('[data-nav-screen]').forEach(function (item) {
    item.addEventListener('click', function (event) {
      event.preventDefault();
      var target = item.getAttribute('data-screen-target') || item.getAttribute('data-nav-screen');
      if (screens.indexOf(target) >= 0) {
        setScreen(target);
      } else {
        showToast('该页面沿用同一视觉，本原型未单独出图');
      }
    });
  });

  document.querySelectorAll('[data-gap]').forEach(function (item) {
    item.addEventListener('click', function (event) {
      event.preventDefault();
      showToast('静态原型：这里只展示样式与布局');
    });
  });

  document.querySelectorAll('details.menu').forEach(function (details) {
    details.addEventListener('toggle', function () {
      if (!details.open) return;
      document.querySelectorAll('details.menu[open]').forEach(function (other) {
        if (other !== details) other.open = false;
      });
    });
  });

  document.addEventListener('click', function (event) {
    if (!event.target.closest('details.menu')) {
      document.querySelectorAll('details.menu[open]').forEach(function (details) {
        details.open = false;
      });
    }
  });

  document.addEventListener('keydown', function (event) {
    if (event.target.matches('input, textarea, select')) return;
    if (event.key !== 'ArrowRight' && event.key !== 'ArrowLeft') return;
    var index = screens.indexOf(screen);
    var next = event.key === 'ArrowRight' ? index + 1 : index - 1;
    if (next < 0) next = screens.length - 1;
    if (next >= screens.length) next = 0;
    setScreen(screens[next]);
  });

  sync();
})();
