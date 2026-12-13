import {describe,it,expect} from 'vitest'
import {trusted} from '../../access-sdk-web'
describe('工作台窗口消息',()=>{
  it('同时要求精确来源、已登记窗口和实例标识',()=>{
    Object.defineProperty(globalThis,'location',{value:{origin:'https://test.local'},configurable:true})
    const child={} as Window
    const event={origin:location.origin,source:child,data:{instance:'a'}} as MessageEvent
    expect(trusted(event,child,'a')).toBe(true)
    expect(trusted(event,{} as Window,'a')).toBe(false)
    expect(trusted(event,child,'b')).toBe(false)
    expect(trusted({...event,origin:'https://other.local'} as MessageEvent,child,'a')).toBe(false)
    expect(trusted(event,null,'a')).toBe(false)
  })
})
