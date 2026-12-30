package cn.wavemill.sleepgateway;

import android.app.*;
import android.util.Base64;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.SecretKey;
import javax.crypto.KeyGenerator;
import javax.crypto.spec.GCMParameterSpec;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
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
    static final String WARD="mqtt://192.168.0.4:1883";
    CheckBox mode,management;
    LinearLayout wardBox;
    EditText[] sensors=new EditText[3];
    int[] ids=new int[3];
    int gateway;
    boolean hospital,manage;
    boolean linked;
    private static final String KEY="sleepgateway.mqtt.v1";
    private SecretKey key() throws Exception {KeyStore ks=KeyStore.getInstance("AndroidKeyStore");ks.load(null);if(!ks.containsAlias(KEY)){KeyGenerator g=KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES,"AndroidKeyStore");g.init(new KeyGenParameterSpec.Builder(KEY,KeyProperties.PURPOSE_ENCRYPT|KeyProperties.PURPOSE_DECRYPT).setBlockModes(KeyProperties.BLOCK_MODE_GCM).setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE).build());g.generateKey();}return (SecretKey)ks.getKey(KEY,null);}
    private String encrypt(String p)throws Exception{Cipher c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.ENCRYPT_MODE,key());return Base64.encodeToString(c.getIV(),Base64.NO_WRAP)+":"+Base64.encodeToString(c.doFinal(p.getBytes(java.nio.charset.StandardCharsets.UTF_8)),Base64.NO_WRAP);}
    private String decrypt(String p)throws Exception{if(p.isEmpty())return "";String[] parts=p.split(":",2);Cipher c=Cipher.getInstance("AES/GCM/NoPadding");c.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Base64.decode(parts[0],Base64.NO_WRAP)));return new String(c.doFinal(Base64.decode(parts[1],Base64.NO_WRAP)),java.nio.charset.StandardCharsets.UTF_8);}
    String savedPassword(String k)throws Exception{
        return prefs.contains(k+"cipher")?decrypt(prefs.getString(k+"cipher","")):prefs.getString(k+"pass","");
    }
    String prefix(){return hospital?"ward.":"";}
    String setting(String key,String defaultValue){return prefs.getString(prefix()+key,defaultValue);}
    void loadFields(boolean ward){
        String k=ward?"ward.":"";
        wardBox.setVisibility(ward?View.VISIBLE:View.GONE);
        broker.setEnabled(!ward);
        broker.setText(ward?WARD:prefs.getString("broker","mqtt://wavemill.cn:1883"));
        id.setText(prefs.getString(k+"id",ward?"":"gw01"));
        id.setHint(ward?"十进制 1–65535，例如 20":"gw01");
        user.setText(prefs.getString(k+"user",""));
        try{pass.setText(savedPassword(k));}
        catch(Exception e){pass.setText("");toast("请重新输入 MQTT 密码");}
    }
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
        if(hospital&&!manage)return recent(lastData,5000)?"正在收帧":"等待业务帧";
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
        mode=new CheckBox(this);mode.setText("医院内网 · C55C 原始 80 字节");
        mode.setChecked(prefs.getBoolean("hospital",false));config.addView(mode);
        label(config,"不勾选时使用开发 JSON。两套账号单独保存，切换时会重载设置。",13,SUB);
        id=field(config,"网关编号","id","gw01",false);
        broker=field(config,"MQTT 地址（含端口）","broker","mqtt://192.168.1.10:1883",false);
        user=field(config,"用户名（可选）","user","",false);pass=field(config,"密码（可选）","pass","",true);
        wardBox=card(config);
        label(wardBox,"医院传感器编号",18,INK);
        label(wardBox,"使用院方登记的十进制编号。按床位对应已有蓝牙绑定，未绑定的床位不会上报。",13,SUB);
        for(int i=0;i<3;i++){
            sensors[i]=field(wardBox,"床位 0"+(i+1),"ward.s"+i,"1–65535，不可重复",false);
            sensors[i].setInputType(InputType.TYPE_CLASS_NUMBER);
        }
        management=new CheckBox(this);management.setText("启用独立管理主题（需院方允许）");
        management.setChecked(prefs.getBoolean("ward.manage",false));wardBox.addView(management);
        label(wardBox,"默认只上报业务帧。新设备请先完成绑定。1883 明文传输，请使用专用账号，仅在可信网络配网。",13,SUB);
        label(config,"仅连接只更新手机。要修改网关模式或编号，请选择配网并发送 Wi-Fi 设置。",13,SUB);
        action(config,"保存并连接 MQTT",v->save(false));
        action(config,"保存并为网关配网",v->save(true));
        label(config,"默认 1883 为明文，账号和睡眠数据可能被截获。仅用测试数据，正式使用请改为受信任的 mqtts 地址。首次配网请打开蓝牙，选择 Sleep- 开头的网关。更换服务器后需重新配网。",14,SUB);
        hospital=mode.isChecked();
        boolean first=setting("broker","").isEmpty();
        loadFields(hospital);
        mode.setOnCheckedChangeListener((b,on)->loadFields(on));
        tab(first?2:0);
        if(!first && !hospital && WARD.equals(setting("broker",""))){
            tab(2);info="请选择医院模式并重新配置编号";
        }else if(!first)connect();
        ui.post(refresh);
    }
    final Runnable refresh=new Runnable(){
        public void run(){
            banner.setText(linked?setting("id","")+"   ·   MQTT 已连接   ·   "+gatewayState():info);
            banner.setTextColor(live()?TEAL:SUB);
            diagnostic.setText("心跳 "+age(heartbeat)+"  ·  数据 "+age(lastData)+"  ·  上报 "+age(receivedAt)
                +"\n订阅 "+sessions+"  ·  心跳 "+beats+"  ·  离线通知 "+disconnects+"  ·  最大间隔 "+maxGap/1000+"秒"
                +"\n其他编号 "+mismatches+"  ·  格式异常 "+invalid);
            if(hospital&&!manage)diagnostic.setText("仅业务帧  ·  末帧 "+age(lastData)+"  ·  格式异常 "+invalid+"  ·  其他编号 "+mismatches);
            if(linked && manage && now()-Math.max(receivedAt,subscribedAt)>15000 && now()-requestedAt>15000){
                requestedAt=now();if(manage)command("list");
            }
            for(Bed b:beds)b.paint();
            scanHint.setText(hospital&&!manage?"仅接收业务帧。扫描与绑定需要网关和手机均开启管理主题。":scanEnd>now()?"扫描中  ·  剩余 "+((scanEnd-now()+999)/1000)+" 秒":"按地址区分同名设备，点击结果绑定床位");
            ui.postDelayed(this,1000);
        }
    };
    class Bed {
        String state="",key="";
        int index;
        long statusAt;
        int crcBad;
        TextView trace;
        JSONObject data;
        long received;
        final ArrayDeque<double[]> history=new ArrayDeque<>();
        TextView badge,hr,rr,mean,details,address,remove;
        void create(int n){
            index=n-1;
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
                if((!key.equals(k)&&!key.isEmpty())||!("streaming".equals(state)||"stale".equals(state)))clear();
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
            if(fresh)s=hospital?WardFrame.postureLabel(data.optInt("posture",-1)):!data.optBoolean("occupied")?"离床":data.optBoolean("motion")?"体动":"在床";
            trace.setText(state.isEmpty()?"":"网关状态 "+state+" · "+age(statusAt)+" · CRC 错 "+crcBad+"\n末帧 "+age(received)+(data==null?"":" · 序号 "+data.optInt("seq")));
            if(hospital){
                String label="传感器 "+ids[index];
                if(fresh && data.optInt("posture",-1)==0)s="无人 / 旧版未报";
                badge.setText(fresh?s:manage&&!state.isEmpty()?s:"等待业务帧");
                address.setText(label+(manage&&!key.isEmpty()?"  ·  "+key:""));
                trace.setText(label+"  ·  末帧 "+age(received)+(manage?"  ·  "+state:""));
            }else {
            badge.setText(live()?s:"等待上报");address.setText(key.isEmpty()?s:key+"  ·  "+(live()?s:"等待网关"));
            }
            remove.setVisibility(manage&&!key.isEmpty()&&live()?View.VISIBLE:View.GONE);
            while(!history.isEmpty()&&now()-history.peek()[0]>=30000)history.remove();
            double sum=0;for(double[] x:history)sum+=x[1];
            hr.setText(fresh&&!data.isNull("hr_bpm")?String.valueOf(Math.round(data.optDouble("hr_bpm"))):"—");
            rr.setText(fresh&&!data.isNull("rr_rpm")?data.optString("rr_rpm"):"—");
            mean.setText(fresh&&!history.isEmpty()?String.valueOf(Math.round(sum/history.size())):"—");
            if(hospital){
                hr.setText(fresh&&!data.isNull("hr_bpm")?data.optString("hr_bpm"):"—");
                details.setText(fresh?"压力 "+data.optInt("pressure")+"  ·  C55C 80 B":"暂无实时读数");
                return;
            }
            details.setText(fresh?"压力 "+data.optInt("pressure")+"   ·   "+data.optInt("rssi")+" dBm   ·   STM "+data.optString("stm"):
                key.isEmpty()?"在设备页扫描并绑定睡眠垫":"暂无实时读数");
        }
    }
    void save(boolean setup){
        String b=broker.getText().toString().trim(),g=id.getText().toString().trim(),u=user.getText().toString(),p=pass.getText().toString();
        boolean ward=mode.isChecked();
        if((p+u).matches("(?s).*[\\r\\n\\x00].*")){toast("账号或密码含非法字符");return;}
        if(ward){
            int number=WardFrame.number(g);
            if(number==0||!b.equals(WARD)){toast("请核对医院网关编号和地址");return;}
            g=Integer.toString(number);
            Set<Integer> used=new HashSet<>();
            for(EditText sensor:sensors){
                int value=WardFrame.number(sensor.getText().toString().trim());
                if(value==0||!used.add(value)){toast("请填写三个不同的十进制传感器编号，范围 1–65535");return;}
            }
        } else if(b.equals(WARD)){toast("该地址用于医院二进制协议，请勾选医院模式");return;}
        try{
            URI uri=URI.create(b);
            if(!b.matches("mqtts?://[^/@?#]+")||uri.getHost()==null||uri.getPort()<1||uri.getPort()>65535||b.getBytes(UTF_8).length>127)
                throw new IllegalArgumentException();
        }catch(Exception e){toast("请输入 mqtt://主机:端口 或 mqtts://主机:端口");return;}
        if(!g.matches("[A-Za-z0-9_-]{1,24}")||u.getBytes(UTF_8).length>63||p.getBytes(UTF_8).length>95||(!p.isEmpty()&&u.isEmpty())){
            toast("检查网关编号、用户名和密码长度");return;
        }
        String secret;
        try{secret=p.isEmpty()?"":encrypt(p);}
        catch(Exception e){toast("无法加密保存，请检查手机安全设置");return;}
        hospital=ward;
        String k=prefix(),config=b+"\n"+u+"\n"+p+"\n"+g;
        SharedPreferences.Editor editor=prefs.edit().putBoolean("hospital",ward).putString(k+"broker",b)
            .putString(k+"id",g).putString(k+"user",u).remove(k+"pass").putString(k+"cipher",secret);
        if(ward){
            config+="\nH1";
            for(int i=0;i<3;i++){
                String v=Integer.toString(WardFrame.number(sensors[i].getText().toString().trim()));
                editor.putString(k+"s"+i,v);config+="\n"+v;
            }
            editor.putBoolean("ward.manage",management.isChecked());
            config+=management.isChecked()?"\n1":"\n0";
        }
        editor.apply();
        connect();
        if(setup)startActivity(new Intent(this,ProvisionActivity.class).putExtra("config",config));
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
        manage=!hospital||prefs.getBoolean("ward.manage",false);
        gateway=WardFrame.number(setting("id",""));
        for(int i=0;i<3;i++)ids[i]=WardFrame.number(setting("s"+i,""));
        if(hospital && (gateway==0||!WARD.equals(setting("broker","")))){info="请检查医院配置";return;}
        if(!hospital && WARD.equals(setting("broker",""))){info="医院地址需要选择医院模式";return;}
        root="sleep/v1/"+setting("id","gw01")+"/";
        info="正在连接 MQTT…";
        try{
            String uri=setting("broker","").replace("mqtts://","ssl://").replace("mqtt://","tcp://");
            MqttAsyncClient c=new MqttAsyncClient(uri,"mobile-"+UUID.randomUUID().toString().substring(0,12),new MemoryPersistence());
            client=c;
            MqttConnectOptions opts=new MqttConnectOptions();opts.setConnectionTimeout(8);opts.setKeepAliveInterval(20);
            opts.setHttpsHostnameVerificationEnabled(true);
            if(!setting("user","").isEmpty()){
                opts.setUserName(setting("user",""));opts.setPassword(savedPassword(prefix()).toCharArray());
            }
            c.setCallback(new MqttCallback(){
                public void connectionLost(Throwable e){failed(c);}
                public void deliveryComplete(IMqttDeliveryToken t){}
                public void messageArrived(String t,MqttMessage m){
                    if(m.getPayload().length>2048)return;
                    if(m.isRetained())return;
                    byte[] bytes=m.getPayload().clone();
                    ui.post(()->{
                        if(client!=c)return;
                        if(hospital&&UPLINK.equals(t))receiveBinary(bytes);
                        else if(t.equals(hospital?root+"events":UPLINK))receiveUplink(new String(bytes,UTF_8));
                    });
                }
            });
            c.connect(opts,null,new IMqttActionListener(){
                public void onFailure(IMqttToken t,Throwable e){failed(c);}
                public void onSuccess(IMqttToken t){
                    ui.post(()->{
                        if(c!=client)return;
                        boolean extra=hospital&&manage;
                        try{c.subscribe(extra?new String[]{UPLINK,root+"events"}:new String[]{UPLINK},
                            extra?new int[]{1,1}:new int[]{1},null,new IMqttActionListener(){
                            public void onFailure(IMqttToken token,Throwable e){failed(c);}
                            public void onSuccess(IMqttToken token){ui.post(()->{if(client==c){
                                if(token.getGrantedQos().length!=(extra?2:1)||token.getGrantedQos()[0]>=128||(extra&&token.getGrantedQos()[1]>=128)){info="MQTT 主题订阅被拒绝，请检查权限";close();return;}
                                linked=true;sessions++;subscribedAt=requestedAt=now();if(manage)command("list");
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
        if(hospital&&!manage){toast("当前为仅业务上报模式");return false;}
        if(!linked||(!live()&&!msg.equals("list"))){toast("请先确认网关在线");return false;}
        try{client.publish(root+"cmd",msg.getBytes(UTF_8),1,false);return true;}
        catch(Exception e){toast("指令发送失败");return false;}
    }
    void receiveBinary(byte[] bytes){
        WardFrame f=WardFrame.parse(bytes);
        if(f==null){invalid++;return;}
        if(f.gateway!=gateway){mismatches++;return;}
        for(int i=0;i<3;i++)if(ids[i]==f.sensor){
            try {
                JSONObject data=new JSONObject();
                data.put("pressure",f.pressure);
                data.put("posture",f.posture);
                if(f.heart10!=0)data.put("hr_bpm",f.heart10/10.0);
                if(f.resp10!=0)data.put("rr_rpm",f.resp10/10.0);
                Bed b=beds[i];
                if(now()-b.received>5000)b.clear();
                lastData=b.received=now();record(lastData);b.data=data;
                if(f.heart10!=0)b.history.add(new double[]{lastData,f.heart10/10.0});
            }catch(org.json.JSONException e){invalid++;}
            return;
        }
        mismatches++;
    }
    void receiveUplink(String body){
        try {
            JSONObject msg=new JSONObject(body);
            if(!setting("id","gw01").equals(msg.optString("gateway_id"))){mismatches++;return;}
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
                    if(hospital&&!status)return;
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
