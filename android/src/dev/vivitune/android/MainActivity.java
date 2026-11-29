package dev.vivitune.android;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.net.*;
import android.os.*;
import android.text.*;
import android.text.format.Formatter;
import android.view.*;
import android.widget.*;
import io.nekohasekai.engine.Engine;
import org.json.*;
import java.text.Collator;
import java.util.*;
import java.util.concurrent.*;

public final class MainActivity extends Activity implements SharedPreferences.OnSharedPreferenceChangeListener {
    private static final int BG=0xff0e1120, CARD=0xff171b2e, LINE=0xff252a44, TEXT=0xffe8eaf6,
            MUTED=0xffa1a7c7, CYAN=0xff22d3ee, VIOLET=0xff8b5cf6, GREEN=0xff34d399;
    private SharedPreferences prefs;
    private Set<String> packages;
    private LinearLayout home,settings,list,nav;
    private EditText link;
    private RadioButton selected,all;
    private Button apps,power,update,ping,homeTab,settingsTab;
    private Switch fastest;
    private TextView status,detail,meta,error,up,down;
    private boolean loading,inSettings;
    private volatile boolean probing,cancelProbe;
    private JSONObject cache=new JSONObject();
    private static final ExecutorService DOWNLOAD=Executors.newSingleThreadExecutor();
    private final Handler timer=new Handler(Looper.getMainLooper());
    private long txBase,rxBase;
    private final Runnable stats=new Runnable(){public void run(){
        int uid=android.os.Process.myUid();
        boolean active=TunnelService.isRunning();
        if(!active){txBase=TrafficStats.getUidTxBytes(uid);rxBase=TrafficStats.getUidRxBytes(uid);}
        up.setText(size(Math.max(0,TrafficStats.getUidTxBytes(uid)-txBase)));
        down.setText(size(Math.max(0,TrafficStats.getUidRxBytes(uid)-rxBase)));
        timer.postDelayed(this,1500);
    }};
    private String size(long n){return Formatter.formatShortFileSize(this,n);}
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private GradientDrawable shape(int color,int border,int radius){
        GradientDrawable g=new GradientDrawable(); g.setColor(color);g.setCornerRadius(dp(radius));g.setStroke(dp(1),border);return g;
    }
    private LinearLayout column(){LinearLayout c=new LinearLayout(this);c.setOrientation(1);return c;}
    private TextView text(LinearLayout parent,String value,int sp,int color){
        TextView t=new TextView(this);t.setText(value);t.setTextSize(sp);t.setTextColor(color);parent.addView(t);return t;
    }
    private Button button(LinearLayout parent,String label,Runnable action){
        Button b=new Button(this);b.setText(label);b.setAllCaps(false);b.setTextColor(TEXT);
        b.setBackground(shape(CARD,LINE,12));b.setOnClickListener(v->action.run());parent.addView(b);return b;
    }
    private LinearLayout card(LinearLayout parent){
        LinearLayout c=column();c.setBackground(shape(CARD,LINE,18));c.setPadding(dp(16),dp(16),dp(16),dp(16));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(14);parent.addView(c,lp);return c;
    }
    private void equal(View v){v.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));}
    private void tab(boolean profile){
        inSettings=profile;home.setVisibility(profile?View.GONE:View.VISIBLE);settings.setVisibility(profile?View.VISIBLE:View.GONE);
        homeTab.setTextColor(profile?MUTED:CYAN);settingsTab.setTextColor(profile?CYAN:MUTED);
    }
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);prefs=getSharedPreferences("vpn",0);packages=new HashSet<>(prefs.getStringSet("packages",Collections.emptySet()));
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN|WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        LinearLayout root=column();root.setBackgroundColor(BG);root.setFitsSystemWindows(true);root.setFocusableInTouchMode(true);setContentView(root);
        LinearLayout brand=new LinearLayout(this);brand.setPadding(dp(20),dp(10),dp(20),dp(8));brand.setGravity(Gravity.CENTER_VERTICAL);root.addView(brand);
        ImageView logo=new ImageView(this);logo.setImageDrawable(getApplicationInfo().loadIcon(getPackageManager()));brand.addView(logo,new LinearLayout.LayoutParams(dp(38),dp(38)));
        TextView title=text(brand,"  ViviTune",23,TEXT);title.setTypeface(Typeface.DEFAULT,Typeface.BOLD);
        ScrollView scroll=new ScrollView(this);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));LinearLayout pages=column();pages.setPadding(dp(18),dp(12),dp(18),dp(16));scroll.addView(pages);
        home=column();settings=column();pages.addView(home);pages.addView(settings);
        LinearLayout hero=card(home);hero.setGravity(Gravity.CENTER);hero.setPadding(dp(12),dp(32),dp(12),dp(26));
        power=new Button(this){
            final android.graphics.Paint pen=new android.graphics.Paint(android.graphics.Paint.ANTI_ALIAS_FLAG);
            @Override protected void onDraw(android.graphics.Canvas canvas){
                super.onDraw(canvas);float x=getWidth()/2f,y=getHeight()/2f,r=dp(22);
                pen.setColor(TEXT);pen.setStyle(android.graphics.Paint.Style.STROKE);
                pen.setStrokeWidth(dp(4));pen.setStrokeCap(android.graphics.Paint.Cap.ROUND);
                canvas.drawArc(x-r,y-r,x+r,y+r,306,288,false,pen);
                canvas.drawLine(x,y-r-dp(5),x,y-dp(2),pen);
            }
        };hero.addView(power);power.setOnClickListener(v->{if(TunnelService.isRunning())startService(new Intent(this,TunnelService.class).setAction(TunnelService.STOP));else connect();});
        power.setLayoutParams(new LinearLayout.LayoutParams(dp(140),dp(140)));power.setTextSize(53);
        status=text(hero,"",20,TEXT);status.setPadding(0,dp(18),0,dp(4));status.setGravity(Gravity.CENTER);status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        detail=text(hero,"",14,MUTED);detail.setGravity(Gravity.CENTER);
        LinearLayout traffic=card(home), pair=new LinearLayout(this);traffic.addView(pair);
        up=metric(pair,"Отправлено",VIOLET);down=metric(pair,"Получено",CYAN);

        LinearLayout profile=card(settings);text(profile,"Профиль",20,TEXT);text(profile,"Ссылка или подписка",14,MUTED);
        link=new EditText(this);link.setSingleLine(true);link.setTextColor(TEXT);link.setHint("vless://… или https://…");
        link.setInputType(android.text.InputType.TYPE_CLASS_TEXT|android.text.InputType.TYPE_TEXT_VARIATION_URI | android.text.InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        link.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);link.setSaveEnabled(false);link.setContentDescription("Ссылка или подписка");
        link.setText(prefs.getString("link",""));profile.addView(link);
        update=button(profile,"Обновить подписку",()->fetch(false));error=text(profile,"",14,0xfffca5a5);
        meta=text(profile,"",14,MUTED);fastest=new Switch(this);fastest.setText("Выбирать самый быстрый сервер");
        fastest.setPadding(0,dp(10),0,dp(10));fastest.setChecked(prefs.getBoolean("fastest",false));profile.addView(fastest);
        fastest.setOnCheckedChangeListener((b,on)->{prefs.edit().putBoolean("fastest",on).apply();ServerSession ss=TunnelService.servers();if(on&&ss!=null)ss.scan();});
        ping=button(profile,"Проверить серверы",this::probeServers);
        list=column();profile.addView(list);
        LinearLayout routing=card(settings);text(routing,"Маршрутизация",20,TEXT);
        RadioGroup modes=new RadioGroup(this);all=new RadioButton(this);selected=new RadioButton(this);
        all.setId(View.generateViewId());selected.setId(View.generateViewId());all.setText("Все приложения");selected.setText("Только выбранные приложения");modes.addView(all);modes.addView(selected);
        modes.check(prefs.getBoolean("selected",false)?selected.getId():all.getId());routing.addView(modes);apps=button(routing,"",this::chooseApps);
        modes.setOnCheckedChangeListener((g,id)->{prefs.edit().putBoolean("selected",selected.isChecked()).apply();refreshApps();});refreshApps();
        nav=new LinearLayout(this);nav.setPadding(dp(12),dp(6),dp(12),dp(6));root.addView(nav);
        homeTab=button(nav,"Главная",()->tab(false));settingsTab=button(nav,"Настройки",()->tab(true));equal(homeTab);equal(settingsTab);
        cache=read("cache");
        link.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int a,int c,int n){}public void afterTextChanged(Editable e){}
            public void onTextChanged(CharSequence s,int a,int b,int c){error.setText("");renderProfile();}});
        tab(state!=null?state.getBoolean("settings"):source().isEmpty());
        txBase=TrafficStats.getUidTxBytes(android.os.Process.myUid());rxBase=TrafficStats.getUidRxBytes(android.os.Process.myUid());
        renderProfile();
    }
    private TextView metric(LinearLayout parent,String label,int color){LinearLayout c=column();parent.addView(c);equal(c);text(c,label,14,MUTED);return text(c,"0 Б",24,color);}
    private String source(){return link.getText().toString().trim();}
    private boolean subscription(){String s=source();return s.startsWith("http://")||s.startsWith("https://");}
    private boolean cached(){return subscription()&&source().equals(prefs.getString("cacheUrl",""))&&cache.has("servers");}
    private JSONObject read(String key){try{return new JSONObject(prefs.getString(key,"{}"));}catch(JSONException e){return new JSONObject();}}
    private void refreshApps(){apps.setVisibility(selected.isChecked()?View.VISIBLE:View.GONE);apps.setText("Выбрать приложения ("+packages.size()+")");}
    private void chooseApps() {
        PackageManager pm = getPackageManager();
        Intent intent = new Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER);
        Map<String, String> labels = new HashMap<>();
        for (ResolveInfo result : pm.queryIntentActivities(intent, 0)) {
            String name = result.activityInfo.packageName;
            if (!name.equals(getPackageName())) {
                labels.put(name, result.activityInfo.applicationInfo.loadLabel(pm).toString());
            }
        }
        List<String> names = new ArrayList<>(labels.keySet());
        Collator collator = Collator.getInstance();
        Collections.sort(names, (a, b) -> {
            int byLabel = collator.compare(labels.get(a), labels.get(b));
            return byLabel != 0 ? byLabel : a.compareTo(b);
        });
        String[] rows = new String[names.size()];
        boolean[] checked = new boolean[names.size()];
        Set<String> draft = new HashSet<>(packages);
        draft.retainAll(names);
        for (int i = 0; i < names.size(); i++) {
            String name = names.get(i);
            rows[i] = labels.get(name) + "\n" + name;
            checked[i] = draft.contains(name);
        }
        new AlertDialog.Builder(this).setTitle("Приложения через VPN")
                .setMultiChoiceItems(rows, checked, (dialog, i, enabled) -> {
                    if (enabled) draft.add(names.get(i));
                    else draft.remove(names.get(i));
                })
                .setPositiveButton("Сохранить", (dialog, which) -> {
                    packages = draft;
                    prefs.edit().putStringSet("packages", new HashSet<>(packages)).apply();
                    refreshApps();
                }).setNegativeButton("Отмена", null).show();
    }

    private void probeServers(){
        ServerSession ss=TunnelService.servers();if(ss!=null){ss.scan();return;}
        if(probing){cancelProbe=true;return;}
        if(!cached()||loading)return;
        JSONArray rows=cache.optJSONArray("servers");if(rows==null)return;
        probing=true;cancelProbe=false;refreshStatus();
        DOWNLOAD.execute(()->{
            JSONObject delays=new JSONObject();String bestKey="";int best=Integer.MAX_VALUE;
            for(int i=0;i<rows.length()&&!isDestroyed()&&!cancelProbe;i++){
                JSONObject r=rows.optJSONObject(i);if(r==null||!r.has("out"))continue;
                String key=r.optString("key");int ms=-1;
                try{ms=(int)Engine.probe(TunnelService.tune(new JSONObject(r.getJSONObject("out").toString())).toString());}
                catch(Exception ignored){}
                try{delays.put(key,ms);}catch(JSONException ignored){}
                if(ms>0&&ms<best){best=ms;bestKey=key;}
            }
            final String choice=bestKey;
            runOnUiThread(()->{if(isDestroyed())return;probing=false;
                SharedPreferences.Editor edit=prefs.edit().putString("delays",delays.toString());
                if(!cancelProbe&&!choice.isEmpty()&&prefs.getBoolean("fastest",false))edit.putString("chosen",choice);
                edit.apply();refreshStatus();
            });
        });
    }
    private void fetch(boolean forConnection){
        if(loading||!subscription()||TunnelService.isRunning())return;
        final String url=source();loading=true;error.setText("");prefs.edit().putString("link",url).apply();refreshStatus();
        DOWNLOAD.execute(()->{
            JSONObject parsed=null;String failure="";
            try{parsed=new JSONObject(Engine.fetchSubscription(url));}
            catch(Exception e){failure=e.getMessage()==null?"Подписка недоступна":e.getMessage();}
            final JSONObject result=parsed;final String message=failure;
            runOnUiThread(()->{
                if(isDestroyed()||isFinishing())return;
                loading=false;
                if(url.equals(source())){
                    if(result!=null){
                        cache=result;
                        prefs.edit().putString("cache",result.toString()).putString("cacheUrl",url)
                            .putLong("fetched",System.currentTimeMillis()).remove("delays").remove("serverNotice").apply();
                    }else error.setText(message+(cached()?" · Сохранён предыдущий список":""));
                }
                refreshStatus();
                if(forConnection&&url.equals(source())){if(cached())authorize();else tab(true);}
            });
        });
    }
    private void renderProfile(){
        boolean sub=subscription(),has=cached(),active=TunnelService.isRunning();
        update.setVisibility(sub?View.VISIBLE:View.GONE);update.setEnabled(!active&&!loading&&!probing);
        update.setText(loading?"Обновление…":"Обновить подписку");error.setVisibility(error.length()>0?View.VISIBLE:View.GONE);
        meta.setVisibility(has?View.VISIBLE:View.GONE);fastest.setVisibility(has?View.VISIBLE:View.GONE);ping.setVisibility(has?View.VISIBLE:View.GONE);ping.setEnabled(!loading);ping.setText(probing?"Остановить проверку":"Проверить серверы");
        list.removeAllViews();if(!has){detail.setText(source().isEmpty()?"Добавьте профиль в настройках":sub?"Подписка":"VLESS");return;}
        String info=cache.optString("title","");if(info.isEmpty())info="Подписка";
        long total=cache.optLong("total"),used=cache.optLong("used"),expiry=cache.optLong("expire");
        if(used>0||total>0)info+=" · "+size(used)+(total>0?" / "+size(total):"");
        if(expiry>0&&expiry<=253402300799L)info+=" · до "+android.text.format.DateFormat.getDateFormat(this).format(new Date(expiry*1000));
        meta.setText(info);String wanted=prefs.getString("chosen","");JSONArray rows=cache.optJSONArray("servers");if(rows==null)return;
        String first="",name="";
        JSONObject delays=read("delays");
        List<JSONObject> display=new ArrayList<>();
        for(int i=0;i<rows.length();i++){
            JSONObject r=rows.optJSONObject(i);if(r==null)continue;
            display.add(r);
            String key=r.optString("key");
            if(r.has("out")&&first.isEmpty())first=key;
            if(key.equals(wanted)&&r.has("out"))name=r.optString("name");
        }
        if(name.isEmpty())wanted=first;
        display.sort(Comparator.comparingInt(row->{
            int ms=delays.optInt(row.optString("key"),0);
            return ms>0?ms:Integer.MAX_VALUE;
        }));
        for(JSONObject r:display){
            String key=r.optString("key"),label=r.optString("name");
            boolean ok=r.has("out");RadioButton b=new RadioButton(this);b.setChecked(ok&&key.equals(wanted));if(b.isChecked())name=label;
            SpannableStringBuilder caption=new SpannableStringBuilder(label);
            if(!ok)caption.append(" · не поддерживается");
            else if(delays.has(key)){
                int ms=delays.optInt(key);
                caption.append(" · ");
                int start=caption.length();
                caption.append(ms>0?ms+" мс":"Нет ответа");
                int color=ms<=0?0xfff87171:ms>500?0xfffbbf24:GREEN;
                caption.setSpan(new android.text.style.ForegroundColorSpan(color),start,caption.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
            }
            b.setText(caption);b.setEnabled(ok&&!loading);list.addView(b);
            b.setOnClickListener(v->{ServerSession ss=TunnelService.servers();if(ss!=null)ss.pick(key);else prefs.edit().putString("chosen",key).apply();renderProfile();});
        }
        detail.setText(name);String notice=prefs.getString("serverNotice","");if(active&&!notice.isEmpty())detail.append(" · "+notice);
    }
    private void connect(){
        if(selected.isChecked()&&packages.isEmpty()){tab(true);chooseApps();return;}
        prefs.edit().putString("link",source()).apply();
        if(subscription()){
            if(!cached()||System.currentTimeMillis()-prefs.getLong("fetched",0)>=cache.optLong("hours",12)*3600000L){fetch(true);return;}
        }else if(!source().startsWith("vless://")||source().length()==8){tab(true);link.setError("Введите ссылку VLESS или адрес подписки");return;}
        authorize();
    }
    private void authorize(){Intent p=VpnService.prepare(this);if(p==null)startTunnel();else startActivityForResult(p,1);}
    private void startTunnel(){startForegroundService(new Intent(this,TunnelService.class).setAction(TunnelService.START));tab(false);}
    @Override protected void onActivityResult(int r,int result,Intent data){super.onActivityResult(r,result,data);if(r==1&&result==RESULT_OK)startTunnel();}
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putBoolean("settings",inSettings);}
    @Override protected void onStart(){super.onStart();prefs.registerOnSharedPreferenceChangeListener(this);refreshStatus();timer.post(stats);}
    @Override protected void onStop(){timer.removeCallbacks(stats);prefs.unregisterOnSharedPreferenceChangeListener(this);super.onStop();}
    @Override protected void onPause(){prefs.edit().putString("link",source()).apply();super.onPause();}
    @Override public void onSharedPreferenceChanged(SharedPreferences p,String k){
        if("status".equals(k))refreshStatus();
        else if("delays".equals(k)||"chosen".equals(k)||"serverNotice".equals(k))renderProfile();
    }
    private void refreshStatus(){
        boolean active=TunnelService.isRunning();String s=prefs.getString("status","Отключено");
        if(!active&&Arrays.asList("Подключено","Подключение…","Отключение…").contains(s))s="Отключено";
        status.setText(loading?"Обновление подписки…":s);status.setTextColor(active?GREEN:TEXT);
        power.setEnabled(!loading&&!probing);power.setContentDescription(active?"Отключить":"Подключить");
        GradientDrawable ring=new GradientDrawable(GradientDrawable.Orientation.TL_BR,new int[]{active?CYAN:0xff354265,active?VIOLET:0xff171b2e});ring.setShape(GradientDrawable.OVAL);ring.setStroke(dp(3),active?CYAN:VIOLET);power.setBackground(ring);
        link.setEnabled(!active&&!loading&&!probing);all.setEnabled(!active);selected.setEnabled(!active);apps.setEnabled(!active);renderProfile();
    }
}