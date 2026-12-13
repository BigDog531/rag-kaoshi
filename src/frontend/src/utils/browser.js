/**
 * 判断是否处于 Windows 桌面浏览器全屏（如 Edge/Chrome 的 F11）。
 * 全屏时浏览器会隐藏标题栏和最小化按钮，网页无法退出，只能提示用户按 F11/Esc。
 */
export function isDesktopBrowserFullscreen({ innerHeight, outerHeight, screenHeight, userAgent }) {
  if (!/Windows/i.test(userAgent || '')) return false
  if (!screenHeight || screenHeight <= 0) return false
  // 必须与屏幕高度基本相等：普通窗口 innerHeight 会小于屏幕，无头浏览器可能反而更大。
  // 已知局限：页面缩放非 100% 时两值可能不相等，会漏报（不误报），不引入 devicePixelRatio 补偿。
  const near = (value) => Math.abs(value - screenHeight) <= 2
  return near(innerHeight) && near(outerHeight)
}
