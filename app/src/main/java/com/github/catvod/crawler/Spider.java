/*
 * Derived from takagen99/Box, commit 258a5fef61578869ae905ca230bdde9e99fc19a8.
 * Licensed under the GNU Affero General Public License, version 3.
 * See the repository LICENSE and NOTICE for upstream provenance.
 *
 * Modified by PROLOGUE on 2026-11-05: removed Box host imports, changed
 * safeDns() to Dns.SYSTEM, and added the siteKey, net and client() host ABI.
 */
package com.github.catvod.crawler;

import android.content.Context;


import java.util.HashMap;
import java.util.List;
import java.util.Map;
import okhttp3.Dns;

public class Spider {

    // Modern FongMi host ABI; assigned before init by SourceAdapter.
    public String siteKey;
    public com.github.catvod.net.Net net;

    public void init(Context context) throws Exception {}

    public void init(Context context, String extend) throws Exception {
        init(context);
    }

    /**
     * 首页数据内容
     *
     * @param filter 是否开启筛选
     * @return
     */
    public String homeContent(boolean filter) throws Exception {
        return "";
    }

    /**
     * 首页最近更新数据 如果上面的homeContent中不包含首页最近更新视频的数据 可以使用这个接口返回
     *
     * @return
     */
    public String homeVideoContent() throws Exception {
        return "";
    }

    /**
     * 分类数据
     *
     * @param tid
     * @param pg
     * @param filter
     * @param extend
     * @return
     */
    public String categoryContent(String tid, String pg, boolean filter, HashMap < String, String > extend) throws Exception {
        return "";
    }

    /**
     * 详情数据
     *
     * @param ids
     * @return
     */
    public String detailContent(List < String > ids) throws Exception {
        return "";
    }

    /**
     * 搜索数据内容
     *
     * @param key
     * @param quick
     * @return
     */
    public String searchContent(String key, boolean quick) throws Exception {
        return "";
    }

    /**
     * 播放信息
     *
     * @param flag
     * @param id
     * @return
     */
    public String searchContent(String key, boolean quick, String pg) throws Exception {
        return "";
    }

    public String playerContent(String flag, String id, List < String > vipFlags) throws Exception {
        return "";
    }

    /**
     * webview解析时使用 可自定义判断当前加载的 url 是否是视频
     *
     * @param url
     * @return
     */
    public boolean manualVideoCheck() throws Exception {
        return false;
    }

    /**
     * 是否手动检测webview中加载的url
     *
     * @return
     */
    public boolean isVideoFormat(String url) throws Exception {
        return false;
    }

    public Object[] proxyLocal(Map < String, String > params) throws Exception {
        return null;
    }

    public void cancelByTag() {

    }

    public void destroy() {}

    /**
     * 直播list
     * @return
     */
    public String liveContent(String url) {
        return "";
    }

    private static final okhttp3.OkHttpClient CLIENT = new okhttp3.OkHttpClient.Builder().connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS).readTimeout(20, java.util.concurrent.TimeUnit.SECONDS).callTimeout(30, java.util.concurrent.TimeUnit.SECONDS).build();

    public static okhttp3.OkHttpClient client() { return CLIENT; }

    public static Dns safeDns() {
        return Dns.SYSTEM;
    }
}
