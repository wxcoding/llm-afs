import { describe, expect, it } from 'vitest'
import { parseSseLine, SseLineReader } from './sse'

// ---------------- parseSseLine ----------------
describe('parseSseLine', () => {
  it('解析标准 data: {...}（带空格）返回 { type: "data", payload }', () => {
    const r = parseSseLine('data: {"content":"hello"}')
    expect(r).toEqual({ type: 'data', payload: { content: 'hello' } })
  })

  it('解析 Spring SSE data:{...}（无空格）同样返回 payload', () => {
    const r = parseSseLine('data:{"content":"hello"}')
    expect(r).toEqual({ type: 'data', payload: { content: 'hello' } })
  })

  it('data:[DONE] 被识别为 { type: "done" } 用于终止流', () => {
    expect(parseSseLine('data:[DONE]')).toEqual({ type: 'done' })
  })

  it('data: [DONE]（带空格）也能识别', () => {
    expect(parseSseLine('data: [DONE]')).toEqual({ type: 'done' })
  })

  it('非 data: 前缀的行返回 null（如注释、空行、心跳）', () => {
    expect(parseSseLine('')).toBeNull()
    expect(parseSseLine(': heartbeat')).toBeNull()
    expect(parseSseLine('event: message')).toBeNull()
    expect(parseSseLine('HTTP/1.1 200 OK')).toBeNull()
  })

  it('data: 后为空字符串返回 null（不是合法的 [DONE] 也不是 JSON）', () => {
    expect(parseSseLine('data:')).toBeNull()
    expect(parseSseLine('data: ')).toBeNull()
  })

  it('data: 后是非 JSON 字符串返回 null（容错，不抛异常）', () => {
    expect(parseSseLine('data: 不是json')).toBeNull()
    expect(parseSseLine('data: {broken')).toBeNull()
  })

  it('payload 是嵌套对象时完整保留', () => {
    const r = parseSseLine('data:{"risk":{"level":"high","signals":["a","b"]}}')
    expect(r).toEqual({
      type: 'data',
      payload: { risk: { level: 'high', signals: ['a', 'b'] } }
    })
  })
})

// ---------------- SseLineReader ----------------
describe('SseLineReader', () => {
  it('feed 一段完整数据，按 \\n 切出所有行', () => {
    const r = new SseLineReader()
    const lines = r.feed('data:{"a":1}\ndata:{"b":2}\n')
    expect(lines).toEqual(['data:{"a":1}', 'data:{"b":2}'])
    expect(r.flush()).toBeNull()
  })

  it('分片拼接：第一块在行中间截断，第二块补全', () => {
    const r = new SseLineReader()
    const first = r.feed('data:{"a":1}\ndata:{"b"')
    expect(first).toEqual(['data:{"a":1}'])
    // 此时 buffer 里留着 'data:{"b"'
    const second = r.feed(':2}\ndata:{"c":3}\n')
    expect(second).toEqual(['data:{"b":2}', 'data:{"c":3}'])
    expect(r.flush()).toBeNull()
  })

  it('flush 取出流结束时没有 \\n 结尾的最后一段', () => {
    const r = new SseLineReader()
    r.feed('data:{"a":1}\n')
    // 流结束，最后一行没 \\n
    r.feed('data:{"b":2}')
    expect(r.flush()).toBe('data:{"b":2}')
    expect(r.flush()).toBeNull() // 重复 flush 返回 null
  })

  it('整个 SSE 流程跑通：标准 Spring SSE 输出被完整解析', () => {
    const r = new SseLineReader()
    const chunks = [
      'data:{"sessionId":"s1","content":"你',
      '好"}\n',
      'data:{"content":"世界"}\n',
      'data:[DONE]',
      '\n'
    ]
    const lines = []
    for (const c of chunks) {
      lines.push(...r.feed(c))
    }
    const tail = r.flush()
    if (tail) lines.push(tail)

    expect(lines).toEqual([
      'data:{"sessionId":"s1","content":"你好"}',
      'data:{"content":"世界"}',
      'data:[DONE]'
    ])
    expect(lines.map(parseSseLine)).toEqual([
      { type: 'data', payload: { sessionId: 's1', content: '你好' } },
      { type: 'data', payload: { content: '世界' } },
      { type: 'done' }
    ])
  })

  it('连续两次 flush 无副作用（幂等）', () => {
    const r = new SseLineReader()
    r.feed('partial')
    expect(r.flush()).toBe('partial')
    expect(r.flush()).toBeNull()
  })
})
