import {describe,expect,it} from 'vitest'
import {arrangeProducts,filterPages,homePages,readPreferences,resolvePages,sections,shiftDay,weekOf} from './workbench'

const products=['studio-a','studio-b','example'].map((instance_key,i)=>({
  id:instance_key,instance_key,product_key:i<2?'studio':'example',name:['A 站','B 站','报表中心'][i],
  product_name:i<2?'智能体':'报表',entry:'/',version:'1'
}))
const menus=products.map(({instance_key},i)=>({instance_key,name:i<2?'智能体列表':'运营报告',path:'/',code:'home'}))
const pages=resolvePages(products,menus)

describe('门户工作台',()=>{
  it('兼容原有收藏和个人偏好，忽略未知字段及错误类型',()=>{
    const p=readPreferences({dark:true,compact:true,favorites:['studio-a',3,'studio-a'],skin:4,sections:['unknown'],items:[false, null, {}]})
    expect(p).toMatchObject({dark:true,compact:true,favorites:['studio-a'],skin:0,sections,items:[]})
    expect(readPreferences(null).pinned).toBeUndefined()
    expect(readPreferences({sections:['tasks','plan','tasks','bad']})).toMatchObject({sections:['tasks','plan']})
  })
  it('菜单和快捷入口按实例授权过滤，保留显式清空',()=>{
    const after=resolvePages(products.slice(1),menus)
    expect(homePages(after,['studio-a:home','example:home'])).toEqual([pages[2]])
    expect(homePages(after,[])).toEqual([])
    expect(homePages(after)).toHaveLength(2)
  })
  it('按菜单名或实例标识定位到唯一入口',()=>{
    expect(filterPages(pages,' 运营报告 ')).toEqual([pages[2]])
    expect(filterPages(pages,'STUDIO-B')).toEqual([pages[1]])
    expect(filterPages(pages,'智能体')).toHaveLength(2)
  })
  it('空间不足时仍优先显示已选中的实例',()=>{
    expect(arrangeProducts(products,'example',2)).toEqual([products[0],products[2]])
    expect(arrangeProducts(products,'example',0)).toEqual([])
    expect(products).toHaveLength(3)
  })
  it('按本地日历计算自然周，支持跨年和闰日',()=>{
    const week=weekOf('2027-01-01')
    expect(week[0]).toEqual({day:'2026-12-27',label:'日'})
    expect(week[6].day).toBe('2027-01-02')
    expect(shiftDay('2024-03-01',-1)).toBe('2024-02-29')
  })
})
