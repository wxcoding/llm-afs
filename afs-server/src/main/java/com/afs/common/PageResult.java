package com.afs.common;

import lombok.AllArgsConstructor;
import lombok.Data;
import lombok.NoArgsConstructor;

import java.util.List;

/**
 * 统一分页返回体
 *
 * @param <T> 列表元素类型
 * @author guanwx
 */
@Data
@NoArgsConstructor
@AllArgsConstructor
public class PageResult<T> {

    /** 当前页数据 */
    private List<T> list;

    /** 总记录数 */
    private long total;

    /** 当前页号（从 1 开始） */
    private int pageNum;

    /** 每页大小 */
    private int pageSize;
}
