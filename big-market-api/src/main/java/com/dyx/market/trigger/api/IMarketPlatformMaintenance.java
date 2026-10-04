package com.dyx.market.trigger.api;
import com.dyx.market.trigger.api.response.Response;
public interface IMarketPlatformMaintenance {Response<Integer> recover(int database,int limit);}
