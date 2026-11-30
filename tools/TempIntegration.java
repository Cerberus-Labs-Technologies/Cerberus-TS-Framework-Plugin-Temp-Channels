import labs.cerberus.ts.*;
import labs.cerberus.ts.event.*;
import labs.cerberus.ts.query.*;
import com.fasterxml.jackson.databind.ObjectMapper;
import java.nio.file.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CopyOnWriteArrayList;
import java.io.*;

/** Real framework with a local in-memory ServerQuery implementation; no external server. */
public class TempIntegration {
    static class Query implements QueryConnection {
        volatile boolean open=true;int next=20;
        final Map<Integer,Map<String,String>> clients=new LinkedHashMap<>(),channels=new LinkedHashMap<>();
        final List<Map<String,String>> messages=new CopyOnWriteArrayList<>();
        final List<String> moves=new CopyOnWriteArrayList<>(),deletes=new CopyOnWriteArrayList<>(),groups=new CopyOnWriteArrayList<>();
        final List<kotlin.jvm.functions.Function1<? super QueryNotification,kotlin.Unit>> notifications=new CopyOnWriteArrayList<>();
        Query() {
            channels.put(1,new HashMap<>(Map.of("cid","1","pid","0","channel_name","Lobby","channel_flag_default","1","channel_flag_permanent","1","channel_flag_semi_permanent","0","channel_description","")));
            client(10,"Anne <Admin>","user-10",false);client(11,"Guest","user-11",false);client(13,"Query","query",true);client(99,"Cerberus Query","own-query",true);
        }
        void client(int id,String name,String uid,boolean query) {
            clients.put(id,new HashMap<>(Map.of("clid",""+id,"cid","1","client_unique_identifier",uid,"client_nickname",name,
                "client_type",query?"1":"0","client_database_id",""+id,"client_servergroups","8")));
        }
        void notify(String name,Map<String,String> row){for(var listener:notifications)listener.invoke(new QueryNotification(name,List.of(row)));}
        public boolean isOpen(){return open;}
        public boolean getSupportsNotifications(){return true;}
        public AutoCloseable onNotification(kotlin.jvm.functions.Function1<? super QueryNotification,kotlin.Unit> callback){notifications.add(callback);return ()->notifications.remove(callback);}
        public AutoCloseable onDisconnect(kotlin.jvm.functions.Function1<? super Throwable,kotlin.Unit> callback){return ()->{};}
        synchronized void join(int id,int cid){clients.get(id).put("cid",""+cid);notify("notifyclientmoved",Map.of("clid",""+id,"ctid",""+cid,"reasonid","0"));}
        public synchronized QueryResponse execute(QueryCommand command) {
            var p=command.getParameters();List<Map<String,String>> rows=List.of();
            switch(command.getName()) {
                case "version": rows=List.of(Map.of("version","6.0.0-fixture"));break;
                case "whoami": rows=List.of(Map.of("client_id","99","client_channel_id",clients.get(99).get("cid"),"virtualserver_id","1"));break;
                case "serverinfo": rows=List.of(Map.of("virtualserver_unique_identifier","fixture-server","virtualserver_name","Temp Channels QA","virtualserver_status","online"));break;
                case "clientlist": rows=clients.values().stream().map(Map::copyOf).toList();break;
                case "clientinfo": rows=List.of(Map.copyOf(clients.get(Integer.parseInt(p.get("clid")))));break;
                case "channellist": rows=channels.values().stream().map(Map::copyOf).toList();break;
                case "channelinfo":
                    var row=channels.get(Integer.parseInt(p.get("cid")));if(row==null)throw new QueryException(new QueryError(768,"invalid channelID",Map.of()));rows=List.of(Map.copyOf(row));break;
                case "channelcreate":
                    int cid=next++;var channel=new HashMap<String,String>();channel.putAll(p);channel.put("cid",""+cid);channel.put("pid",p.getOrDefault("cpid","0"));
                    channel.putIfAbsent("channel_flag_permanent","0");channel.putIfAbsent("channel_flag_semi_permanent","0");channel.putIfAbsent("channel_description","");
                    channels.put(cid,channel);join(99,cid);rows=List.of(Map.of("cid",""+cid));break;
                case "clientmove":
                    int id=Integer.parseInt(p.get("clid")),target=Integer.parseInt(p.get("cid"));
                    if(!channels.containsKey(target))throw new QueryException(new QueryError(768,"invalid channelID",Map.of()));
                    join(id,target);moves.add(id+":"+target);break;
                case "channeldelete":
                    int targetId=Integer.parseInt(p.get("cid"));
                    if(!"0".equals(p.get("force")))throw new IllegalStateException("Forced deletion is forbidden in this fixture");
                    if(clients.values().stream().anyMatch(c->c.get("cid").equals(""+targetId)))throw new IllegalStateException("Channel occupied");
                    channels.remove(targetId);deletes.add(""+targetId);notify("notifychanneldeleted",Map.of("cid",""+targetId,"reasonid","1"));break;
                case "channeledit": channels.get(Integer.parseInt(p.get("cid"))).putAll(p);break;
                case "setclientchannelgroup": groups.add(p.get("cgid")+":"+p.get("cid")+":"+p.get("cldbid"));break;
                case "sendtextmessage": messages.add(Map.copyOf(p));break;
                case "use":case "clientupdate":case "servernotifyregister":break;
                case "servergrouplist":rows=List.of(Map.of("sgid","8","name","Guest","type","1"));break;
                case "channelgrouplist":rows=List.of(Map.of("cgid","5","name","Channel Admin","type","1"));break;
                default:throw new IllegalStateException("Unexpected Query command: "+command.getName());
            }
            return new QueryResponse(rows,new QueryError(0,"ok",Map.of()));
        }
        public void close(){open=false;}
    }
    public static void main(String[] args) throws Exception {
        var base=Files.createTempDirectory("cerberus-temp-integration-");var plugins=Files.createDirectories(base.resolve("jars"));var data=base.resolve("data");
        var pluginConfig=data.resolve("plugins/temp-channels/config.yml");Files.createDirectories(pluginConfig.getParent());
        Files.writeString(pluginConfig,"delete-delay-seconds: 5\ncreation-cooldown-seconds: 5\nowner-channel-group-id: 5\n");
        var env=new HashMap<>(System.getenv());env.put("CERBERUS_DATA_DIRECTORY",data.toString());env.put("CERBERUS_PLUGIN_DIRECTORY",plugins.toString());
        env.put("CERBERUS_PASSWORD","fixture-only");env.put("CERBERUS_WEB_ENABLED","true");env.put("CERBERUS_REST_HOST","127.0.0.1");env.put("CERBERUS_REST_PORT",args.length>0?args[0]:"5182");
        var query=new Query();var config=BotConfig.Companion.load(base.resolve("unused.properties"),env);
        try(var bot=new CerberusBot(config,connection->query)) {
            var scopes=new HashSet<String>();for(var verb:List.of("GET","POST","PUT","PATCH","DELETE")){scopes.add(verb+" /api/plugins/*");scopes.add(verb+" /api/web/*");}
            var admin=bot.getTokens().generate(scopes,Duration.ofHours(1));var read=bot.getTokens().generate(Set.of("GET /api/plugins/*","GET /api/web/*"),Duration.ofHours(1));
            bot.start();var deadline=System.nanoTime()+Duration.ofSeconds(20).toNanos();
            while(bot.getState()!=BotState.CONNECTED && !bot.getFailed() && System.nanoTime()<deadline)Thread.sleep(25);
            if(bot.getState()!=BotState.CONNECTED)throw new IllegalStateException("Fixture startup failed");
            var mapper=new ObjectMapper();var metadata=base.resolve("metadata.json");
            Files.writeString(metadata,mapper.writeValueAsString(Map.of("url","http://127.0.0.1:"+env.get("CERBERUS_REST_PORT"),"mode","fixture","admin",admin,"read",read,"data",data.toString())));
            metadata.toFile().setReadable(false,false);metadata.toFile().setReadable(true,true);System.out.println("READY "+metadata);
            var input=new BufferedReader(new InputStreamReader(System.in));
            for(String line;(line=input.readLine())!=null;) {
                if(line.equals("stop"))break;
                if(line.startsWith("join ")){var parts=line.split(" ");query.join(Integer.parseInt(parts[1]),Integer.parseInt(parts[2]));}
                if(line.startsWith("chat ")) {
                    var parts=line.split(" ",3);int id=Integer.parseInt(parts[1]);var client=query.clients.get(id);
                    bot.getCommands().handle(new TextMessage(id,client.get("client_unique_identifier"),client.get("client_nickname"),1,parts[2]));
                }
                if(line.equals("admin"))bot.getPermissions().grantUser("user-10","tempchannels.admin",1);
                if(line.equals("dump"))synchronized(query){System.out.println("DUMP "+mapper.writeValueAsString(Map.of("channels",query.channels,"moves",query.moves,"queryChannel",query.clients.get(99).get("cid"),"deletes",query.deletes,"groups",query.groups,"messages",query.messages)));}
                System.out.println("DONE");
            }
        }
    }
}
