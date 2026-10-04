package com.dyx.market.market.platform;

import com.dyx.market.market.reward.RewardRepository;
import com.dyx.market.trigger.api.dto.AssetReserveRequestDTO;
import com.dyx.market.trigger.api.support.AssetCommands;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Service;
import java.math.BigDecimal;
import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.Map;
import java.util.UUID;

@Service
@ConditionalOnProperty(name="platform.growth.storage-enabled",havingValue="true")
public class GameService {
    public record Start(String requestId,boolean allowCreditFallback){}
    public record Move(int sequence,int first,int second){}
    private static final BigDecimal FEE=new BigDecimal("20.000000"),MAX_REWARD=new BigDecimal("12.000000");
    private final PlatformStore store;private final MarketAssets assets;private final OwnerRewardService rewards;private final BudgetIntents budgets;private final java.time.Clock clock;
    @Value("${platform.game.enabled:false}")private boolean enabled;
    @org.springframework.beans.factory.annotation.Autowired
    public GameService(PlatformStore store,MarketAssets assets,OwnerRewardService rewards,BudgetIntents budgets){this(store,assets,rewards,budgets,java.time.Clock.systemUTC());}
    GameService(PlatformStore store,MarketAssets assets,OwnerRewardService rewards,BudgetIntents budgets,java.time.Clock clock){this.store=store;this.assets=assets;this.rewards=rewards;this.budgets=budgets;this.clock=clock;}
    public Object start(String user,Start request){
        if(request==null)throw AssetCommands.invalid("游戏入场意图不能为空");AssetCommands.identifier(request.requestId(),64);
        String hash=PlatformStore.hash(store.encode(request));var old=store.user(user,()->store.jdbc.queryForList("SELECT * FROM user_game WHERE user_id=? AND request_id=?",user,request.requestId()));
        if(!old.isEmpty()){if(!hash.equals(old.get(0).get("input_hash")))throw AssetCommands.invalid("原局入场支付选择不能改变");advance(user,(String)old.get(0).get("game_id"));return query(user,(String)old.get(0).get("game_id"));}
        if(!enabled)throw new com.dyx.market.types.exception.AppException("GAME_NOT_ACCEPTED","连连看尚未开放");var rule=rewards.rule("game_prize");if(rule.version()!=1||rule.amount().compareTo(MAX_REWARD)!=0)throw new com.dyx.market.types.exception.AppException("GAME_NOT_ACCEPTED","首版游戏须发布 game_prize@1 的12 P最大成绩奖励合同");
        var balance=assets.balance(user);BigDecimal g=balance.getAvailableGameCredit().min(FEE),p=FEE.subtract(g);
        if(p.signum()>0&&!request.allowCreditFallback())throw new com.dyx.market.types.exception.AppException("GAME_NOT_ACCEPTED","G 不足20；需要明确同意使用 P 补足");
        long now=clock.millis();String id="game_"+UUID.randomUUID().toString().replace("-","");String day=DateTimeFormatter.BASIC_ISO_DATE.format(Instant.ofEpochMilli(now).atZone(ZoneId.of("Asia/Shanghai")).toLocalDate());
        var asset=AssetReserveRequestDTO.builder().userId(user).operationId(id).businessNo(id).owner("GAME").credit(p).gameCredit(g).acceptedAt(now).readyUntil(now+60000).build();
        Map<String,Object> draft=store.userTransaction(user,()->{
            lockOwner(user);var winner=store.jdbc.queryForList("SELECT * FROM user_game WHERE user_id=? AND request_id=?",user,request.requestId());if(!winner.isEmpty())return winner.get(0);
            var owner=store.jdbc.queryForMap("SELECT active_game FROM user_game_owner WHERE user_id=?",user);if(owner.get("active_game")!=null)throw new com.dyx.market.types.exception.AppException("GAME_NOT_ACCEPTED","已有一局在途，请查原局");
            store.jdbc.update("INSERT IGNORE INTO user_game_day (user_id,day_key) VALUES (?,?)",user,day);
            if(PlatformStore.number(store.jdbc.queryForMap("SELECT started_count FROM user_game_day WHERE user_id=? AND day_key=? FOR UPDATE",user,day),"started_count")>=2)throw new com.dyx.market.types.exception.AppException("GAME_NOT_ACCEPTED","站点日最多两局");
            String board=store.encode(LinkBoard.create());store.jdbc.update("INSERT INTO user_game (game_id,user_id,request_id,input_hash,day_key,state,original_board,board,asset_request,rule_snapshot,reward_intent,accepted_at) VALUES (?,?,?,?,?,'CREATED',?,?,?,?,?,?)",id,user,request.requestId(),hash,day,board,board,store.encode(asset),store.encode(rule),"prize_"+id,now);
            store.jdbc.update("UPDATE user_game_owner SET active_game=? WHERE user_id=?",id,user);return required(user,id,false);
        });
        if(!hash.equals(draft.get("input_hash")))throw AssetCommands.invalid("同一入场编号的内容冲突");advance(user,(String)draft.get("game_id"));return query(user,(String)draft.get("game_id"));
    }
    private void advance(String user,String id){
        if(!store.user(user,()->store.recoveryAllowed("GAME",id)))return;
        var game=store.user(user,()->required(user,id,false));var asset=store.decode((String)game.get("asset_request"),AssetReserveRequestDTO.class);
        try{
            if("CREATED".equals(game.get("state"))){
                // Central hold and the user-local entry hold both precede activation.
                if(!moveState(user,id,"CREATED","RESERVING"))return;
                var rule=store.decode((String)game.get("rule_snapshot"),RewardRepository.Rule.class);
                if(!budgets.hold((String)game.get("reward_intent"),user,rule,MAX_REWARD)||!"READY".equals(assets.reserve(asset).getState())){cancelUnstarted(user,id);return;}
                if(!moveState(user,id,"RESERVING","ACTIVATING"))return;
                if(!"ACTIVE".equals(assets.activate(asset).getState())){cancelUnstarted(user,id);return;}
                boolean armed=store.userTransaction(user,()->{
                    lockOwner(user);var current=required(user,id,true);if(!"ACTIVATING".equals(current.get("state")))return false;
                    long started=clock.millis();
                    String startDay=DateTimeFormatter.BASIC_ISO_DATE.format(Instant.ofEpochMilli(started).atZone(ZoneId.of("Asia/Shanghai")).toLocalDate());
                    store.jdbc.update("INSERT IGNORE INTO user_game_day (user_id,day_key) VALUES (?,?)",user,startDay);
                    if(store.jdbc.update("UPDATE user_game_day SET started_count=started_count+1 WHERE user_id=? AND day_key=? AND started_count<2",user,startDay)!=1)return false;
                    store.jdbc.update("UPDATE user_game SET state='ARMED',day_key=?,started_at=?,deadline=? WHERE user_id=? AND game_id=? AND state='ACTIVATING'",startDay,started,started+300000,user,id);return true;
                });if(!armed){cancelUnstarted(user,id);return;}
            }
            game=store.user(user,()->required(user,id,false));
            if("ARMED".equals(game.get("state")))moveState(user,id,"ARMED","RUNNING");
            game=store.user(user,()->required(user,id,false));
            if("RUNNING".equals(game.get("state"))&&clock.millis()>=PlatformStore.number(game,"deadline"))end(user,id,"TIMEOUT");
        }catch(RuntimeException ignored){store.user(user,()->{store.recoveryFailed("GAME",id);return null;});}
    }
    public Object move(String user,String id,Move request){
        if(request==null||request.sequence()<1||request.sequence()>100)throw AssetCommands.invalid("动作序号须为1至100");String hash=PlatformStore.hash(store.encode(request));
        Object response=store.userTransaction(user,()->{
            lockOwner(user);var game=required(user,id,true);
            var prior=store.jdbc.queryForList("SELECT input_hash,response FROM user_game_move WHERE user_id=? AND game_id=? AND sequence=?",user,id,request.sequence());
            if(!prior.isEmpty()){if(!hash.equals(prior.get(0).get("input_hash")))throw AssetCommands.invalid("原动作内容不能改变");return store.decode((String)prior.get(0).get("response"),Map.class);}
            if(!"RUNNING".equals(game.get("state"))||clock.millis()>=PlatformStore.number(game,"deadline"))throw AssetCommands.invalid("本局未开始或已结束，请查询原局");
            if(request.sequence()!=PlatformStore.number(game,"move_sequence")+1)throw AssetCommands.invalid("动作须按服务端下一序号提交");
            int[] board=store.decode((String)game.get("board"),int[].class);boolean legal=LinkBoard.legal(board,request.first(),request.second());int pairs=(int)PlatformStore.number(game,"pairs_cleared");
            if(legal){board[request.first()]=0;board[request.second()]=0;pairs++;}
            store.jdbc.update("UPDATE user_game SET board=?,move_sequence=?,pairs_cleared=? WHERE user_id=? AND game_id=?",store.encode(board),request.sequence(),pairs,user,id);
            if(pairs==18)endLocked(user,id,game,"WIN");
            var result=view(required(user,id,false));result.put("legal",legal);
            store.jdbc.update("INSERT INTO user_game_move (user_id,game_id,sequence,input_hash,response,accepted_at) VALUES (?,?,?,?,?,?)",user,id,request.sequence(),hash,store.encode(result),clock.millis());return result;
        });advance(user,id);return response;
    }
    public Object exit(String user,String id){
        var game=store.user(user,()->required(user,id,false));if(List.of("CREATED","RESERVING","ACTIVATING","RELEASING").contains(game.get("state")))cancelUnstarted(user,id);
        else{advance(user,id);end(user,id,"EXIT");advance(user,id);}return query(user,id);
    }
    private void end(String user,String id,String reason){store.userTransaction(user,()->{lockOwner(user);var game=required(user,id,true);if("RUNNING".equals(game.get("state")))endLocked(user,id,game,reason);return null;});}
    private void endLocked(String user,String id,Map<String,Object> game,String result){
        long now=clock.millis(),elapsed=now-PlatformStore.number(game,"started_at");BigDecimal reward=BigDecimal.ZERO;
        if("WIN".equals(result))reward=new BigDecimal(elapsed<=60000?"12.000000":elapsed<=180000?"8.000000":"5.000000");
        store.jdbc.update("UPDATE user_game SET state='RESULT_PENDING',result=?,result_credit=?,ended_at=? WHERE user_id=? AND game_id=? AND state='RUNNING'",result,reward,now,user,id);
        // The completed result is immutable before releasing the one-active-game gate.
        store.jdbc.update("UPDATE user_game_owner SET active_game=NULL WHERE user_id=? AND active_game=?",user,id);
    }
    private void fulfill(Map<String,Object> game){
        String user=(String)game.get("user_id"),id=(String)game.get("game_id"),intent=(String)game.get("reward_intent");BigDecimal amount=(BigDecimal)game.get("result_credit");String claim=null;
        var asset=store.decode((String)game.get("asset_request"),AssetReserveRequestDTO.class);
        if(!"SETTLED".equals(assets.finish(asset,asset.getCredit(),asset.getGameCredit()).getState()))return;
        if(amount.signum()>0){var base=store.decode((String)game.get("rule_snapshot"),RewardRepository.Rule.class);var rule=new RewardRepository.Rule(base.version(),base.title(),base.budgetId(),amount);claim=rewards.acceptReserved(intent,user,"game_prize",id,"lifetime",id,rule).getClaimId();}else budgets.release(intent);
        String receipt=claim;store.user(user,()->store.jdbc.update("UPDATE user_game SET state='SETTLED',claim_id=? WHERE user_id=? AND game_id=? AND state='RESULT_PENDING'",receipt,user,id));
    }
    private void cancelUnstarted(String user,String id){
        boolean releasing=store.userTransaction(user,()->{lockOwner(user);var current=required(user,id,true);if("RELEASING".equals(current.get("state")))return true;
            if(!List.of("CREATED","RESERVING","ACTIVATING").contains(current.get("state")))return false;
            store.jdbc.update("UPDATE user_game SET state='RELEASING' WHERE user_id=? AND game_id=?",user,id);return true;});if(!releasing)return;
        var game=store.user(user,()->required(user,id,false));var asset=store.decode((String)game.get("asset_request"),AssetReserveRequestDTO.class);var current=assets.query(asset);
        if("ACTIVE".equals(current.getState()))assets.finish(asset,BigDecimal.ZERO,BigDecimal.ZERO);else assets.cancel(asset);
        budgets.releaseOriginal((String)game.get("reward_intent"),user,store.decode((String)game.get("rule_snapshot"),RewardRepository.Rule.class),MAX_REWARD);
        store.userTransaction(user,()->{lockOwner(user);store.jdbc.update("UPDATE user_game SET state='CANCELLED',result='CANCELLED',ended_at=? WHERE user_id=? AND game_id=? AND state='RELEASING'",clock.millis(),user,id);store.jdbc.update("UPDATE user_game_owner SET active_game=NULL WHERE user_id=? AND active_game=?",user,id);return null;});
    }
    public Object query(String user,String id){AssetCommands.identifier(id,64);advance(user,id);return store.user(user,()->view(required(user,id,false)));}
    public Object recent(String user){return store.user(user,()->store.jdbc.queryForList("SELECT * FROM user_game WHERE user_id=? ORDER BY accepted_at DESC LIMIT 20",user).stream().map(this::view).toList());}
    public Object firstTask(String user,boolean claim){
        var original=rewards.query(user,"first_game","global","lifetime");var facts=store.user(user,()->store.jdbc.queryForList("SELECT game_id,ended_at FROM user_game WHERE user_id=? AND state='SETTLED' AND result IN ('WIN','EXIT','TIMEOUT') ORDER BY ended_at LIMIT 1",user));
        if(claim&&original==null){if(facts.isEmpty())throw AssetCommands.invalid("需要一局入场消费已结算并结束的游戏");original=rewards.accept(user,"first_game","global","lifetime",(String)facts.get(0).get("game_id"),rewards.rule("first_game"));}
        var view=new java.util.LinkedHashMap<String,Object>();view.put("eligible",!facts.isEmpty());view.put("claim",original);return view;
    }
    public int recover(int database,int limit){if((database!=1&&database!=2)||limit<1||limit>50)throw AssetCommands.invalid("游戏恢复范围非法");int count=0;
        var rows=com.dyx.market.middleware.db.router.DBRouterTemplate.executeOnDb(recoveryRouter(),database,()->store.jdbc.queryForList("SELECT * FROM user_game g WHERE state NOT IN ('SETTLED','CANCELLED') AND "+com.dyx.market.infrastructure.workflow.WorkflowRetry.filter("GAME","g.game_id")+" ORDER BY accepted_at LIMIT ?",limit));
        for(var game:rows){String user=(String)game.get("user_id"),id=(String)game.get("game_id");try{if(List.of("CREATED","RESERVING","ACTIVATING","RELEASING").contains(game.get("state"))&&clock.millis()-PlatformStore.number(game,"accepted_at")>60000)cancelUnstarted(user,id);else advance(user,id);
            var current=store.user(user,()->required(user,id,false));if("RESULT_PENDING".equals(current.get("state")))fulfill(current);count++;}catch(RuntimeException ignored){store.user(user,()->{store.recoveryFailed("GAME",id);return null;});}}return count;
    }
    private com.dyx.market.middleware.db.router.strategy.IDBRouterStrategy recoveryRouter(){return store.router();}
    private boolean moveState(String user,String id,String from,String to){return store.user(user,()->store.jdbc.update("UPDATE user_game SET state=? WHERE user_id=? AND game_id=? AND state=?",to,user,id,from)==1);}
    private void lockOwner(String user){store.jdbc.update("INSERT INTO user_game_owner (user_id) VALUES (?) ON DUPLICATE KEY UPDATE user_id=user_game_owner.user_id",user);store.jdbc.queryForList("SELECT user_id FROM user_game_owner WHERE user_id=? FOR UPDATE",user);}
    private Map<String,Object> required(String user,String id,boolean lock){var rows=store.jdbc.queryForList("SELECT * FROM user_game WHERE user_id=? AND game_id=?"+(lock?" FOR UPDATE":""),user,id);if(rows.isEmpty())throw AssetCommands.invalid("本局不存在或不属于当前用户");return rows.get(0);}
    private java.util.LinkedHashMap<String,Object> view(Map<String,Object> game){var safe=new java.util.LinkedHashMap<>(game);safe.remove("original_board");safe.remove("input_hash");safe.remove("rule_snapshot");safe.remove("reward_intent");var asset=store.decode((String)safe.remove("asset_request"),AssetReserveRequestDTO.class);safe.put("entryP",asset.getCredit());safe.put("entryG",asset.getGameCredit());
        if(!List.of("RUNNING","RESULT_PENDING","SETTLED").contains(game.get("state")))safe.remove("board");
        var claim=rewards.query((String)game.get("user_id"),"game_prize",(String)game.get("game_id"),"lifetime");safe.put("rewardClaim",claim);safe.put("rewardDelivered",claim!=null&&"delivered".equals(claim.getState()));safe.put("entrySettled","SETTLED".equals(game.get("state")));return safe;}
}
