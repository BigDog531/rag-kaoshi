/** localStorage 在隐私模式/禁用 Cookie 时可能抛错；统一吞掉，页面逻辑只关心值。 */
export function readStorage(key) {
  try {
    return localStorage.getItem(key)
  } catch {
    return null
  }
}

export function writeStorage(key, value) {
  try {
    if (value === null || value === undefined || value === '') {
      localStorage.removeItem(key)
    } else {
      localStorage.setItem(key, String(value))
    }
  } catch {
    // 存储不可用时只影响下次恢复，不影响当前页面
  }
}
