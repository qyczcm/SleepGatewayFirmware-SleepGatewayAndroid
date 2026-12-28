package cn.wavemill.sleepgateway;

import android.app.*;
import android.content.*;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.text.InputType;
import android.view.*;
import android.widget.*;
import org.eclipse.paho.client.mqttv3.*;
import org.eclipse.paho.client.mqttv3.persist.MemoryPersistence;
import org.json.JSONObject;
import java.net.URI;
import java.util.*;
import static java.nio.charset.StandardCharsets.UTF_8;

public class MainActivity extends Activity {
    static final int INK=0xff18324a, SUB=0xff526d80, TEAL=0xff00695e, MINT=0xffdaf4ea, WHITE=0xffffffff;
    final Handler ui=new Handler(Looper.getMainLooper());
    final Bed[] beds={new Bed(),new Bed(),new Bed()};
    final Map<String,TextView> nearby=new LinkedHashMap<>();
    SharedPreferences prefs;
    TextView banner,scanHint;
    LinearLayout panel,results;
    LinearLayout[] pages=new LinearLayout[3];
    TextView[] tabs=new TextView[3];
    EditText broker,user,pass,id;
    MqttAsyncClient client;
    static final String UPLINK="/wm/sxu/200/wifi/pub";
    String root,info="请在设置中填写 MQTT 服务器";
    boolean linked;
    long heartbeat,scanEnd;
    static long now(){return SystemClock.elapsedRealtime();}
    long receivedAt, subscribedAt, requestedAt, lastData, maxGap;
    int sessions, mismatches, invalid, beats, disconnects;
    boolean explicitOffline;
    TextView diagnostic;
    boolean recent(long stamp,long age){return stamp!=0&&now()-stamp<age;}
    boolean live(){return linked&&!explicitOffline&&(recent(heartbeat,25000)||recent(receivedAt,10000));}
    String age(long t){return t==0?"未收到":(now()-t)/1000+"秒前";}
    String gatewayState(){
        if(explicitOffline)return "收到离线通知";
        if(recent(heartbeat,25000))return "网关在线";
        if(recent(receivedAt,10000))return "上报正常 · 心跳延迟";
        return receivedAt==0?"等待网关首包":"上报中断";
    }
    void record(long t){
        if(receivedAt>0)maxGap=Math.max(maxGap,t-receivedAt);
        receivedAt=t;explicitOffline=false;
    }
    int dp(int v){return Math.round(v*getResources().getDisplayMetrics().density);}
    GradientDrawable fill(int color){
        GradientDrawable d=new GradientDrawable();d.setColor(color);d.setCornerRadius(dp(16));return d;
    }
    LinearLayout box(LinearLayout parent,boolean row){
        LinearLayout l=new LinearLayout(this);l.setOrientation(row?0:1);
        if(parent!=null)parent.addView(l,-1,-2);
        return l;
    }
    LinearLayout card(LinearLayout parent){
        LinearLayout l=box(parent,false);l.setBackground(fill(WHITE));l.setPadding(dp(14),dp(12),dp(14),dp(12));
        ((LinearLayout.LayoutParams)l.getLayoutParams()).topMargin=dp(12);return l;
    }
    TextView label(LinearLayout l,String str,int size,int color){
        TextView v=new TextView(this);v.setText(str);v.setTextSize(size);v.setTextColor(color);
        v.setPadding(0,dp(4),0,dp(4));if(size>=18)v.setTypeface(Typeface.DEFAULT_BOLD);
        if(l.getOrientation()==0)l.addView(v,new LinearLayout.LayoutParams(0,-2,1));else l.addView(v,-1,-2);
        return v;
    }
    TextView action(LinearLayout l,String str,View.OnClickListener click){
        TextView v=label(l,str,15,WHITE);v.setBackground(fill(TEAL));v.setGravity(Gravity.CENTER);
        v.setMinHeight(dp(48));v.setOnClickListener(click);
        ((LinearLayout.LayoutParams)v.getLayoutParams()).topMargin=dp(8);return v;
    }
    EditText field(LinearLayout l,String title,String k,String hint,boolean secret){
        label(l,title,13,SUB);EditText v=new EditText(this);v.setSingleLine(true);
        v.setInputType(InputType.TYPE_CLASS_TEXT|(secret?InputType.TYPE_TEXT_VARIATION_PASSWORD:InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS));
        v.setHint(hint);v.setTextSize(16);v.setText(prefs.getString(k,k.equals("id")?"gw01":""));l.addView(v,-1,-2);return v;
    }
    void toast(String s){Toast.makeText(this,s,Toast.LENGTH_SHORT).show();}
    void tab(int k){
        for(int i=0;i<3;i++){
            pages[i].setVisibility(i==k?View.VISIBLE:View.GONE);
            tabs[i].setBackground(fill(i==k?INK:0));tabs[i].setTextColor(i==k?WHITE:SUB);
        }
        ((ScrollView)panel.getParent()).scrollTo(0,0);
    }
    @Override public void onCreate(Bundle saved){
        super.onCreate(saved);prefs=getSharedPreferences("bridge",MODE_PRIVATE);
        ScrollView scroll=new ScrollView(this);scroll.setBackgroundColor(0xffeff4f7);
        SystemBarInsets.apply(scroll);panel=box(null,false);scroll.addView(panel);
        panel.setPadding(dp(18),dp(24),dp(18),dp(36));setContentView(scroll);
        label(panel,"眠桥   /   睡眠监测",24,INK);banner=label(panel,"",14,SUB);
        diagnostic=label(panel,"",12,SUB);
        LinearLayout nav=box(panel,true);
        for(int i=0;i<3;i++){
            int k=i;tabs[i]=action(nav,new String[]{"实时","设备","设置"}[i],v->tab(k));
            pages[i]=box(panel,false);
        }
        for(int i=0;i<3;i++)beds[i].create(i+1);
        LinearLayout search=card(pages[1]);
        action(search,"扫描附近的睡眠垫",v->{
            if(command("scan")){nearby.clear();results.removeAllViews();scanEnd=now()+15000;}
        });
        scanHint=label(search,"",13,SUB);results=box(search,false);
        LinearLayout config=card(pages[2]);
        label(config,"网关连接",19,INK);
        id=field(config,"网关编号","id","gw01",false);
        broker=field(config,"MQTT 地址（含端口）","broker","mqtt://192.168.1.10:1883",false);
        user=field(config,"用户名（可选）","user","",false);pass=field(config,"密码（可选）","pass","",true);
        action(config,"保存并连接 MQTT",v->save(false));
        action(config,"保存并为网关配网",v->save(true));
        label(config,"默认 1883 为明文，账号和睡眠数据可能被截获。仅用测试数据，正式使用请改为受信任的 mqtts 地址。首次配网请打开蓝牙，选择 Sleep- 开头的网关。更换服务器后需重新配网。",14,SUB);
        boolean first=broker.length()==0;
        if(first) broker.setText("mqtt://wavemill.cn:1883");
        tab(first?2:0);
        if(!first) connect();
        ui.post(refresh);
    }
    final Runnable refresh=new Runnable(){
        public void run(){
            banner.setText(linked?prefs.getString("id","")+"   ·   MQTT 已连接   ·   "+gatewayState():info);
            banner.setTextColor(live()?TEAL:SUB);
            diagnostic.setText("心跳 "+age(heartbeat)+"  ·  数据 "+age(lastData)+"  ·  上报 "+age(receivedAt)
                +"\n订阅 "+sessions+"  ·  心跳 "+beats+"  ·  离线通知 "+disconnects+"  ·  最大间隔 "+maxGap/1000+"秒"
                +"\n其他编号 "+mismatches+"  ·  格式异常 "+invalid);
            if(linked && now()-Math.max(receivedAt,subscribedAt)>15000 && now()-requestedAt>15000){
                requestedAt=now();command("list");
            }
            for(Bed b:beds)b.paint();
            scanHint.setText(scanEnd>now()?"扫描中  ·  剩余 "+((scanEnd-now()+999)/1000)+" 秒":"按地址区分同名设备，点击结果绑定床位");
            ui.postDelayed(this,1000);
        }
    };
    class Bed {
        String state="",key="";
        long statusAt;
        int crcBad;
        TextView trace;
        JSONObject data;
        long received;
        final ArrayDeque<double[]> history=new ArrayDeque<>();
        TextView badge,hr,rr,mean,details,address,remove;
        void create(int n){
            LinearLayout l=card(pages[0]),title=box(l,true);
            label(title,"床位 0"+n,18,INK);badge=label(title,"",14,TEAL);badge.setGravity(Gravity.END);
            LinearLayout values=box(l,true);
            hr=label(values,"—",28,TEAL);rr=label(values,"—",28,INK);mean=label(values,"—",28,INK);
            LinearLayout units=box(l,true);
            for(String s:new String[]{"心率 bpm","呼吸 次/分","30 秒均值¹"})label(units,s,12,SUB);
            details=label(l,"",13,SUB);
            trace=label(l,"",12,SUB);
            l=card(pages[1]);label(l,"床位 0"+n,18,INK);address=label(l,"",14,SUB);
            remove=action(l,"解除绑定",v->new AlertDialog.Builder(MainActivity.this).setMessage("解除床位 0"+n+" 的绑定？")
                .setNegativeButton("取消",null).setPositiveButton("解除",(d,i)->command(n+" -")).show());
            remove.setBackground(fill(MINT));remove.setTextColor(TEAL);
            if(n==3)label(pages[0],"¹ 最近 30 秒内收到的有效心率均值",12,SUB);
        }
        void clear(){data=null;history.clear();received=0;}
        void accept(JSONObject o,boolean status){
            String k=o.optString("key");
            if(status){
                state=o.optString("state");
                statusAt=now();crcBad=o.optInt("crc_bad");
                if(!key.equals(k)||!("streaming".equals(state)||"stale".equals(state)))clear();
                key=k;
            } else if(!k.isEmpty()&&k.equals(key)){
                if(now()-received>5000)clear();
                data=o;received=now();
                double value=o.optDouble("hr_bpm");
                if(value>0)history.add(new double[]{received,value});
            }
        }
        void paint(){
            boolean fresh=live()&&data!=null&&now()-received<=5000;
            String s;
            switch(state){
                case "unbound":s="未绑定";break;
                case "connecting":s="连接中";break;
                case "disconnected":s="蓝牙断开";break;
                case "stale":s="网关未收新帧";break;
                case "streaming":s="手机等待数据";break;
                default:s=state.isEmpty()?"等待状态":"已连接 · 等待数据";
            }
            if(fresh)s=!data.optBoolean("occupied")?"离床":data.optBoolean("motion")?"体动":"在床";
            trace.setText(state.isEmpty()?"":"网关状态 "+state+" · "+age(statusAt)+" · CRC 错 "+crcBad+"\n末帧 "+age(received)+(data==null?"":" · 序号 "+data.optInt("seq")));
            badge.setText(live()?s:"等待上报");address.setText(key.isEmpty()?s:key+"  ·  "+(live()?s:"等待网关"));
            remove.setVisibility(!key.isEmpty()&&live()?View.VISIBLE:View.GONE);
            while(!history.isEmpty()&&now()-history.peek()[0]>=30000)history.remove();
            double sum=0;for(double[] x:history)sum+=x[1];
            hr.setText(fresh&&!data.isNull("hr_bpm")?String.valueOf(Math.round(data.optDouble("hr_bpm"))):"—");
            rr.setText(fresh&&!data.isNull("rr_rpm")?data.optString("rr_rpm"):"—");
            mean.setText(fresh&&!history.isEmpty()?String.valueOf(Math.round(sum/history.size())):"—");
            details.setText(fresh?"压力 "+data.optInt("pressure")+"   ·   "+data.optInt("rssi")+" dBm   ·   STM "+data.optString("stm"):
                key.isEmpty()?"在设备页扫描并绑定睡眠垫":"暂无实时读数");
        }
    }
    void save(boolean setup){
        String b=broker.getText().toString().trim(),g=id.getText().toString().trim(),u=user.getText().toString(),p=pass.getText().toString();
        try{
            URI uri=URI.create(b);
            if(!b.matches("mqtts?://[^/@?#]+")||uri.getHost()==null||uri.getPort()<1||uri.getPort()>65535||b.getBytes(UTF_8).length>127)
                throw new IllegalArgumentException();
        }catch(Exception e){toast("请输入 mqtt://主机:端口 或 mqtts://主机:端口");return;}
        if(!g.matches("[A-Za-z0-9_-]{1,24}")||u.getBytes(UTF_8).length>63||p.getBytes(UTF_8).length>95||(!p.isEmpty()&&u.isEmpty())){
            toast("检查网关编号、用户名和密码长度");return;
        }
        prefs.edit().putString("broker",b).putString("id",g).putString("user",u).putString("pass",p).apply();
        connect();
        if(setup)startActivity(new Intent(this,ProvisionActivity.class).putExtra("config",b+"\n"+u+"\n"+p+"\n"+g));
        else tab(0);
    }
    void close(){
        MqttAsyncClient old=client;client=null;linked=false;heartbeat=receivedAt=lastData=0;explicitOffline=false;
        if(old!=null)new Thread(()->{try{old.disconnectForcibly(0,300,false);}catch(Exception ignored){}
            try{old.close(true);}catch(Exception ignored){}}).start();
    }
    final Runnable retry=this::connect;
    void connect(){
        ui.removeCallbacks(retry);close();
        for(Bed b:beds){b.clear();b.key=b.state="";}
        nearby.clear();results.removeAllViews();scanEnd=0;
        root="sleep/v1/"+prefs.getString("id","gw01")+"/";
        info="正在连接 MQTT…";
        try{
            String uri=prefs.getString("broker","").replace("mqtts://","ssl://").replace("mqtt://","tcp://");
            MqttAsyncClient c=new MqttAsyncClient(uri,"mobile-"+UUID.randomUUID().toString().substring(0,12),new MemoryPersistence());
            client=c;
            MqttConnectOptions opts=new MqttConnectOptions();opts.setConnectionTimeout(8);opts.setKeepAliveInterval(20);
            opts.setHttpsHostnameVerificationEnabled(true);
            if(!prefs.getString("user","").isEmpty()){
                opts.setUserName(prefs.getString("user",""));opts.setPassword(prefs.getString("pass","").toCharArray());
            }
            c.setCallback(new MqttCallback(){
                public void connectionLost(Throwable e){failed(c);}
                public void deliveryComplete(IMqttDeliveryToken t){}
                public void messageArrived(String t,MqttMessage m){
                    if(m.getPayload().length>2048)return;
                    String body=new String(m.getPayload(),UTF_8);boolean retained=m.isRetained();
                    ui.post(()->{if(client==c&&UPLINK.equals(t)&&!retained)receiveUplink(body);});
                }
            });
            c.connect(opts,null,new IMqttActionListener(){
                public void onFailure(IMqttToken t,Throwable e){failed(c);}
                public void onSuccess(IMqttToken t){
                    ui.post(()->{
                        if(c!=client)return;
                        try{c.subscribe(UPLINK,1,null,new IMqttActionListener(){
                            public void onFailure(IMqttToken token,Throwable e){failed(c);}
                            public void onSuccess(IMqttToken token){ui.post(()->{if(client==c){
                                if(token.getGrantedQos().length!=1||token.getGrantedQos()[0]>=128){info="MQTT 主题订阅被拒绝，请检查权限";close();return;}
                                linked=true;sessions++;subscribedAt=requestedAt=now();command("list");
                            }});}
                        });}catch(Exception e){failed(c);}
                    });
                }
            });
        }catch(Exception e){failed(client);}
    }
    void failed(MqttAsyncClient c){
        ui.post(()->{if(client==c&&!isDestroyed()){close();info="MQTT 连接失败，5 秒后重试";ui.removeCallbacks(retry);ui.postDelayed(retry,5000);}});
    }
    boolean command(String msg){
        if(!linked||(!live()&&!msg.equals("list"))){toast("请先确认网关在线");return false;}
        try{client.publish(root+"cmd",msg.getBytes(UTF_8),1,false);return true;}
        catch(Exception e){toast("指令发送失败");return false;}
    }
    void receiveUplink(String body){
        try {
            JSONObject msg=new JSONObject(body);
            if(!prefs.getString("id","gw01").equals(msg.optString("gateway_id"))){mismatches++;return;}
            String event=msg.getString("event");
            if(event.equals("status"))body=msg.getString("state");
            else if(event.equals("error"))body=msg.getString("error");
            receive(event,body,false);
        } catch(org.json.JSONException ignored){invalid++;}
    }
    void receive(String path,String body,boolean retained){
        if(path.equals("status")){
            if(body.equals("offline")){heartbeat=lastData=receivedAt=0;explicitOffline=true;disconnects++;for(Bed b:beds)b.clear();}
            else if(body.equals("online")&&!retained){heartbeat=now();beats++;record(heartbeat);}
            return;
        }
        if(path.equals("error")){toast(body.equals("duplicate")?"该设备已绑定":body.equals("occupied")?"请先解除原有绑定":"网关操作失败");return;}
        if(path.equals("cmd"))return;
        try{
            JSONObject o=new JSONObject(body);
            if(path.matches("bed0[1-3]/(data|status)")){
                boolean status=path.endsWith("status");
                if(!retained){
                    Bed bed=beds[path.charAt(4)-'1'];
                    if(status && o.has("state") && o.has("key"))record(now());
                    if(!status && o.has("seq") && !bed.key.isEmpty() && bed.key.equals(o.optString("key"))){
                        lastData=now();record(lastData);
                    }
                    bed.accept(o,status);
                }
            }else if(path.equals("found")&&!retained&&now()<scanEnd){
                String key=o.getString("key");
                if(!key.matches("[01]:[0-9A-F]{12}"))return;
                TextView v=nearby.get(key);
                if(v==null){
                    v=action(results,"",view->new AlertDialog.Builder(this).setTitle("绑定 "+key)
                        .setItems(new String[]{"床位 01","床位 02","床位 03"},(d,i)->command((i+1)+" "+key)).show());
                    nearby.put(key,v);
                }
                v.setText(o.optString("name")+"   ·   "+o.optInt("rssi")+" dBm\n"+key);
            }
        }catch(Exception ignored){}
    }
    @Override protected void onDestroy(){ui.removeCallbacksAndMessages(null);close();super.onDestroy();}
}




