/**
 * 字典工具
 * 配合后端字典系统使用
 */
import request from '@/utils/request';

// 字典缓存
const dictCache = {};
const dictNameCache = {};

/**
 * 批量获取字典
 * @param {Array<string>} dictCodes - 字典类型编码列表
 * @returns {Promise<Object>}
 */
export async function getBatchDict(dictCodes) {
    try {
        const res = await request.post('/sys/dict/batch', dictCodes, { silent: true });
        if (res.success) {
            // 更新缓存
            Object.keys(res.data).forEach(dictCode => {
                dictCache[dictCode] = res.data[dictCode];

                const nameMap = {};
                res.data[dictCode].forEach(item => {
                    nameMap[item.itemCode] = item.itemName;
                });
                dictNameCache[dictCode] = nameMap;
            });

            return res.data;
        }
    } catch (error) {
        console.error('批量获取字典失败', error);
    }
    
    return {};
}

/**
 * 获取字典项名称
 * @param {string} dictCode - 字典类型编码
 * @param {string} itemCode - 字典项编码
 * @returns {string}
 */
export function getDictName(dictCode, itemCode) {
    if (!itemCode) return '';
    
    // 先从缓存获取
    if (dictNameCache[dictCode] && dictNameCache[dictCode][itemCode]) {
        return dictNameCache[dictCode][itemCode];
    }
    
    // 缓存不存在，返回原始值
    return itemCode;
}

/**
 * 获取字典选项（用于下拉选择）
 * @param {string} dictCode - 字典类型编码
 * @returns {Array}
 */
export function getDictOptions(dictCode) {
    if (dictCache[dictCode]) {
        return dictCache[dictCode].map(item => ({
            label: item.itemName,
            value: item.itemCode
        }));
    }
    return [];
}

/**
 * 初始化常用字典（在应用启动时调用）
 */
export async function initCommonDicts() {
    const commonDicts = [
        'knowledge_status',
        'knowledge_category',
        'audit_status',
        'user_role'
    ];
    
    await getBatchDict(commonDicts);
    console.log('[字典工具] 常用字典初始化完成');
}

// 默认导出
export default {
    getBatchDict,
    getDictName,
    getDictOptions,
    initCommonDicts
};
