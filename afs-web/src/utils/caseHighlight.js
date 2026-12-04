/**
 * 案例话术高亮通用工具
 * 纯函数化抽取 escapeHtml，使 v-html 注入路径可独立单测（XSS 回归护栏）
 * 各页面保留自己的 RISK_RULES/RISK_PATTERN，通过 highlightWith 传入
 */

/**
 * HTML 转义：防止用户输入被浏览器当作标签渲染（v-html 注入路径的最后一道关卡）
 */
export function escapeHtml(text) {
  return String(text || '').replace(/[&<>"']/g, c => ({
    '&': '&amp;',
    '<': '&lt;',
    '>': '&gt;',
    '"': '&quot;',
    "'": '&#39;'
  }[c]))
}

/**
 * 通用"先转义再高亮"函数
 * 转义在前确保原文中的 <script> 等标签不会被执行；高亮用的 <mark> 是安全标签
 * @param {string} text 原文
 * @param {RegExp} pattern 要高亮的关键词正则（需含 g 标志）
 */
export function highlightWith(text, pattern) {
  return escapeHtml(text).replace(pattern, match => `<mark class="risk-mark">${match}</mark>`)
}
