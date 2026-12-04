/**
 * SSE 流解析工具
 * 纯函数化抽取自 chat/index.vue，使解析逻辑可独立单测
 */

/**
 * 解析单条 SSE 行
 * @param {string} line 原始行（不含 \n）
 * @returns {{ type: 'data', payload: any } | { type: 'done' } | null}
 *   - { type: 'data', payload }：成功解析的 JSON
 *   - { type: 'done' }：收到 [DONE] 结束标记
 *   - null：非 data: 行、[DONE] 之前的空数据、或 JSON 解析失败
 */
export function parseSseLine(line) {
  if (!line.startsWith('data:')) return null
  const data = line.substring(5).trimStart()
  if (data === '[DONE]') return { type: 'done' }
  if (!data) return null
  try {
    return { type: 'data', payload: JSON.parse(data) }
  } catch {
    return null
  }
}

/**
 * SSE 流 buffer 分片拼接器
 * fetch ReadableStream 通过 TextDecoder 吐出的 chunk 可能在任意字节截断，
 * 本类负责攒够完整的 \n 分隔行再吐出去。
 */
export class SseLineReader {
  constructor() {
    this._buffer = ''
  }

  /**
   * 喂入一段新的 chunk
   * @param {string} chunk
   * @returns {string[]} 完整的行（不含最后的不完整分片）
   */
  feed(chunk) {
    this._buffer += chunk
    const lines = this._buffer.split('\n')
    // 最后一段可能被网络分片截断，留到下一个分片拼接
    this._buffer = lines.pop() ?? ''
    return lines
  }

  /**
   * 流正常结束时调用，取出可能残留的最后一段（无 \n 结尾）
   * @returns {string|null}
   */
  flush() {
    if (this._buffer) {
      const remaining = this._buffer
      this._buffer = ''
      return remaining
    }
    return null
  }
}
