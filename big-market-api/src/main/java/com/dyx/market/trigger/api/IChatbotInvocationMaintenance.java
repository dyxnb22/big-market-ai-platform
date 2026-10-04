package com.dyx.market.trigger.api;
import com.dyx.market.trigger.api.response.Response;
/** Internal bounded recovery. It never starts a second supplier attempt. */
public interface IChatbotInvocationMaintenance {Response<Integer> recover(int database,int limit);Response<Integer> recoverTools(int database,int limit);}
