import { describe, expect, it } from 'vitest'
import { isDesktopBrowserFullscreen } from '../browser'

describe('isDesktopBrowserFullscreen', () => {
  const win = {
    innerHeight: 1080,
    outerHeight: 1080,
    screenHeight: 1080,
    userAgent: 'Mozilla/5.0 (Windows NT 10.0; Win64; x64) Edge/158.0',
  }

  it('识别 Windows 浏览器 F11 全屏', () => {
    expect(isDesktopBrowserFullscreen(win)).toBe(true)
  })

  it('普通最大化窗口不误报', () => {
    expect(
      isDesktopBrowserFullscreen({ ...win, innerHeight: 900, outerHeight: 1040 }),
    ).toBe(false)
  })

  it('视口大于屏幕（无头浏览器）不误报', () => {
    expect(
      isDesktopBrowserFullscreen({ ...win, innerHeight: 900, outerHeight: 900, screenHeight: 600 }),
    ).toBe(false)
  })

  it('三值相等按全屏处理（纯数值无法区分无头浏览器）', () => {
    expect(
      isDesktopBrowserFullscreen({ ...win, innerHeight: 720, outerHeight: 720, screenHeight: 720 }),
    ).toBe(true)
  })

  it('±2px 容差内按全屏处理', () => {
    expect(
      isDesktopBrowserFullscreen({ ...win, innerHeight: 1078, outerHeight: 1078 }),
    ).toBe(true)
  })

  it('超出 ±2px 容差不提示', () => {
    expect(
      isDesktopBrowserFullscreen({ ...win, innerHeight: 1077, outerHeight: 1077 }),
    ).toBe(false)
  })

  it('非 Windows 系统不提示', () => {
    expect(
      isDesktopBrowserFullscreen({ ...win, userAgent: 'Mozilla/5.0 (Macintosh; Intel Mac OS X)' }),
    ).toBe(false)
  })

  it('屏幕尺寸未知时不提示', () => {
    expect(isDesktopBrowserFullscreen({ ...win, screenHeight: 0 })).toBe(false)
  })
})
