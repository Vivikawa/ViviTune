package dev.vivitune.android;

import android.app.*;
import android.content.*;
import android.content.pm.*;
import android.graphics.Typeface;
import android.graphics.drawable.*;
import android.content.res.ColorStateList;
import android.net.*;
import android.os.*;
import android.text.*;
import android.text.format.Formatter;
import android.text.style.ForegroundColorSpan;
import android.text.style.RelativeSizeSpan;
import android.view.*;
import android.widget.*;
import io.nekohasekai.engine.Engine;
import org.json.*;
import java.text.Collator;
import java.util.*;
import java.util.concurrent.*;

public final class MainActivity extends Activity implements SharedPreferences.OnSharedPreferenceChangeListener {
    static final String SETUP_PROFILE="dev.vivitune.android.SETUP_PROFILE";
    private static final int SCAN_QR=3;
    private static final String PROFILE_HINT="Укажите ссылку VLESS или адрес подписки";
    private static final int HOME=0, SERVERS=1, SETTINGS=2;
    private static final int[] NAV_ICONS={R.drawable.ic_home,R.drawable.ic_servers,R.drawable.ic_settings};
    private int bg,card,surface,line,ink,muted,accent,aqua,warning,red,page;
    private SharedPreferences prefs;
    private Set<String> packages;
    private LinearLayout home,settings,servers,empty,list;
    private ScrollView scroll;
    private TrafficChart chart;
    private EditText link;
    private ImageButton reveal;
    private RadioButton selected,all;
    private Button apps,power,paste,qr,update,ping,allServers,mobileServers,versionButton,appUpdate;
    private final Button[] tabs=new Button[3];
    private Switch fastest;
    private TextView status,detail,meta,error,summary,up,down,route,subtitle,updateInfo;
    private boolean loading,mobileOnly,checking,downloading;
    private String version;
    private long retryAt;
    private ServerScan offline;
    private JSONObject cache=new JSONObject();
    private static final ExecutorService DOWNLOAD=Executors.newSingleThreadExecutor();
    // The tile can start a tunnel even after the activity goes into the background.
    static int pendingBeforeConnect;
    private final Handler timer=new Handler(Looper.getMainLooper());
    private final Runnable stats=new Runnable(){public void run(){
        if(page==HOME){
            boolean active=TunnelService.isRunning();
            int uid=android.os.Process.myUid();
            long tx=active?Math.max(0,TrafficStats.getUidTxBytes(uid)-TunnelService.txBase):0;
            long rx=active?Math.max(0,TrafficStats.getUidRxBytes(uid)-TunnelService.rxBase):0;
            up.setText(size(tx));down.setText(size(rx));
            if(active)chart.sample(TunnelService.startedAt,tx,rx);
            subtitle.setText(active?android.text.format.DateUtils.formatElapsedTime(
                    (SystemClock.elapsedRealtime()-TunnelService.startedAt)/1000):"Нажмите, чтобы подключиться");
        }
        if(page==SERVERS)updateProgress();
        timer.postDelayed(this,1000);
    }};

    private String size(long n){return Formatter.formatShortFileSize(this,n);}
    private int dp(int n){return Math.round(n*getResources().getDisplayMetrics().density);}
    private GradientDrawable shape(int color,int border,int radius){
        GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(radius));g.setStroke(dp(1),border);return g;
    }
    private LinearLayout column(){LinearLayout c=new LinearLayout(this);c.setOrientation(LinearLayout.VERTICAL);return c;}
    private LinearLayout row(LinearLayout parent){
        LinearLayout r=new LinearLayout(this);r.setGravity(Gravity.CENTER_VERTICAL);parent.addView(r);return r;
    }
    private void equal(View v){v.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));}
    private void gap(LinearLayout parent,int n){parent.addView(new Space(this),dp(n),dp(n));}
    private void rule(LinearLayout parent){
        View v=new View(this);v.setBackgroundColor(line);parent.addView(v,-1,1);
    }
    private TextView text(LinearLayout parent,String value,int sp,int color){
        TextView t=new TextView(this);t.setText(value);t.setTextSize(sp);t.setTextColor(color);parent.addView(t);return t;
    }
    private TextView title(LinearLayout parent,String value,int sp){
        TextView t=text(parent,value,sp,ink);t.setTypeface(Typeface.DEFAULT_BOLD);t.setLetterSpacing(-0.02f);return t;
    }
    private Drawable icon(int id,int color){
        Drawable d=getDrawable(id).mutate();d.setTint(color);return d;
    }
    private void style(Button b,int color,int fill,int border,int radius){
        b.setTextColor(new ColorStateList(new int[][]{{-android.R.attr.state_enabled},{}},new int[]{muted,color}));
        b.setBackground(new RippleDrawable(ColorStateList.valueOf(0x29888888),shape(fill,border,radius),null));
    }
    private Button button(LinearLayout parent,String label,Runnable action){
        Button b=new Button(this);b.setText(label);b.setAllCaps(false);b.setTextSize(15);
        b.setStateListAnimator(null);b.setMinHeight(dp(48));b.setMinWidth(0);b.setPadding(dp(8),dp(6),dp(8),dp(6));
        b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));b.setCompoundDrawablePadding(dp(6));
        style(b,ink,card,line,10);b.setOnClickListener(v->action.run());parent.addView(b);return b;
    }
    private LinearLayout card(LinearLayout parent){
        LinearLayout c=column();c.setBackground(shape(card,line,16));c.setPadding(dp(18),dp(16),dp(18),dp(16));
        LinearLayout.LayoutParams lp=new LinearLayout.LayoutParams(-1,-2);lp.bottomMargin=dp(14);parent.addView(c,lp);return c;
    }
    private void tab(int next){
        if(page!=next)scroll.scrollTo(0,0);
        page=next;
        home.setVisibility(next==HOME?View.VISIBLE:View.GONE);
        settings.setVisibility(next==SETTINGS?View.VISIBLE:View.GONE);
        for(int i=0;i<tabs.length;i++){
            int color=i==page?accent:muted;
            tabs[i].setSelected(i==page);tabs[i].setTextColor(color);
            tabs[i].setCompoundDrawablesWithIntrinsicBounds(null,icon(NAV_ICONS[i],color),null,null);
        }
        if(next!=SETTINGS)getSystemService(android.view.inputmethod.InputMethodManager.class)
                .hideSoftInputFromWindow(link.getWindowToken(),0);
        if(next==HOME)refreshStatus();else renderProfile();
    }
    @Override protected void onCreate(Bundle state){
        super.onCreate(state);
        bg=getColor(R.color.background);card=getColor(R.color.card);surface=getColor(R.color.surface);
        line=getColor(R.color.line);ink=getColor(R.color.text);muted=getColor(R.color.muted);
        accent=getColor(R.color.accent);aqua=getColor(R.color.aqua);red=getColor(R.color.error);warning=getColor(R.color.warning);
        prefs=getSharedPreferences("vpn",0);packages=new HashSet<>(prefs.getStringSet("packages",Collections.emptySet()));
        version=UpdateJob.version(this);
        getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN|WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        LinearLayout root=column();root.setBackgroundColor(bg);root.setFitsSystemWindows(true);root.setFocusableInTouchMode(true);setContentView(root);
        LinearLayout brand=row(root);brand.setPadding(dp(20),dp(8),dp(20),dp(8));
        ImageView logo=new ImageView(this);logo.setImageDrawable(getApplicationInfo().loadIcon(getPackageManager()));
        brand.addView(logo,dp(36),dp(36));gap(brand,10);equal(title(brand,"ViviTune",23));
        versionButton=button(brand,"",()->{
            tab(SETTINGS);scroll.post(()->scroll.fullScroll(View.FOCUS_DOWN));
            if(!available().isEmpty())updateApp();
        });
        versionButton.setTextSize(14);versionButton.setLayoutParams(new LinearLayout.LayoutParams(-2,-2));
        scroll=new ScrollView(this);scroll.setFillViewport(true);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));
        LinearLayout pages=column();pages.setPadding(dp(18),dp(12),dp(18),dp(8));scroll.addView(pages);
        home=column();settings=column();pages.addView(home,new LinearLayout.LayoutParams(-1,-2,1));pages.addView(settings);
        buildHome();
        buildSettings();
        buildServers(pages,state);
        rule(root);
        LinearLayout nav=row(root);nav.setPadding(dp(8),dp(6),dp(8),dp(6));
        String[] names={"Главная","Серверы","Настройки"};
        for(int i=0;i<tabs.length;i++){
            int destination=i;
            Button b=button(nav,names[i],()->tab(destination));equal(b);b.setTextSize(13);
            style(b,muted,bg,bg,10);tabs[i]=b;
        }
        cache=ServerScan.read(prefs,"cache");
        link.addTextChangedListener(new TextWatcher(){public void beforeTextChanged(CharSequence s,int a,int c,int n){}public void afterTextChanged(Editable e){}
            public void onTextChanged(CharSequence s,int a,int b,int c){retryAt=0;error.setText("");renderProfile();}});
        if(state==null&&(source().isEmpty()||SETUP_PROFILE.equals(getIntent().getAction())))promptProfile();
        else tab(state!=null?state.getInt("page"):HOME);
        UpdateJob.schedule(getApplicationContext());
    }

    private void buildHome(){
        LinearLayout hero=column();hero.setGravity(Gravity.CENTER);home.addView(hero,new LinearLayout.LayoutParams(-1,-2,1));
        hero.setPadding(0,dp(12),0,dp(28));
        power=new PowerButton(this);
        int diameter=dp(getResources().getConfiguration().screenHeightDp>=820?212:172);
        hero.addView(power,diameter,diameter);
        power.setOnClickListener(v->{
            if(TunnelService.isRunning())TunnelService.setEnabled(this,false);
            else connect();
        });
        gap(hero,14);status=title(hero,"",27);status.setGravity(Gravity.CENTER);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        gap(hero,3);subtitle=text(hero,"",15,muted);subtitle.setGravity(Gravity.CENTER);

        LinearLayout connection=card(home);connection.setPadding(dp(16),dp(2),dp(16),dp(2));
        detail=shortcut(connection,"Сервер",R.drawable.ic_servers,()->tab(cached()?SERVERS:SETTINGS));
        rule(connection);
        route=shortcut(connection,"Маршрутизация",R.drawable.ic_route,()->tab(SETTINGS));

        LinearLayout traffic=card(home);title(traffic,"Трафик за сеанс",17);gap(traffic,16);
        LinearLayout pair=row(traffic);
        up=metric(pair,"Отправлено",R.drawable.ic_up,accent);
        View divider=new View(this);divider.setBackgroundColor(line);pair.addView(divider,1,dp(48));
        gap(pair,16);down=metric(pair,"Получено",R.drawable.ic_down,aqua);
        chart=new TrafficChart(this);
        LinearLayout.LayoutParams plot=new LinearLayout.LayoutParams(-1,dp(64));plot.topMargin=dp(18);
        traffic.addView(chart,plot);
    }
    private TextView metric(LinearLayout parent,String label,int id,int color){
        LinearLayout c=column();parent.addView(c);equal(c);
        TextView name=text(c,label,14,muted);name.setCompoundDrawablesWithIntrinsicBounds(icon(id,color),null,null,null);
        name.setCompoundDrawablePadding(dp(4));gap(c,4);return title(c,"0 Б",24);
    }
    private TextView shortcut(LinearLayout parent,String label,int id,Runnable action){
        LinearLayout r=row(parent);r.setPadding(0,dp(15),0,dp(15));
        r.setBackground(new RippleDrawable(ColorStateList.valueOf(0x29888888),null,shape(ink,ink,10)));
        r.setOnClickListener(v->action.run());
        ImageView img=new ImageView(this);img.setImageDrawable(icon(id,accent));img.setBackground(shape(surface,line,10));
        img.setPadding(dp(9),dp(9),dp(9),dp(9));r.addView(img,dp(40),dp(40));gap(r,12);
        LinearLayout labels=column();r.addView(labels);equal(labels);text(labels,label,13,muted);
        TextView value=text(labels,"",16,ink);value.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));
        ImageView arrow=new ImageView(this);arrow.setImageDrawable(icon(R.drawable.ic_arrow,muted));r.addView(arrow);
        return value;
    }
    private void buildSettings(){
        title(settings,"Настройки",26);gap(settings,16);
        LinearLayout profile=card(settings);title(profile,"Профиль",18);gap(profile,10);
        text(profile,"Ссылка или подписка",14,muted);gap(profile,6);
        link=new EditText(this);link.setSingleLine(true);link.setTextSize(15);link.setTextColor(ink);
        link.setHint("vless://… или https://…");link.setHintTextColor(muted);
        link.setBackground(null);link.setPadding(dp(12),dp(8),0,dp(8));
        link.setInputType(InputType.TYPE_CLASS_TEXT|InputType.TYPE_TEXT_VARIATION_URI|InputType.TYPE_TEXT_FLAG_NO_SUGGESTIONS);
        link.setImportantForAutofill(View.IMPORTANT_FOR_AUTOFILL_NO);link.setSaveEnabled(false);link.setContentDescription("Ссылка или подписка");
        link.setImeOptions(android.view.inputmethod.EditorInfo.IME_FLAG_NO_PERSONALIZED_LEARNING);
        link.setTransformationMethod(android.text.method.PasswordTransformationMethod.getInstance());
        link.setText(prefs.getString("link",""));
        LinearLayout address=row(profile);address.setBackground(shape(bg,line,10));address.addView(link);equal(link);
        reveal=new ImageButton(this);reveal.setContentDescription("Показать ссылку");reveal.setImageDrawable(icon(R.drawable.ic_eye,muted));
        reveal.setBackgroundColor(0);address.addView(reveal,dp(48),dp(48));
        reveal.setOnClickListener(v->{
            boolean show=link.getTransformationMethod()!=null;
            link.setTransformationMethod(show?null:android.text.method.PasswordTransformationMethod.getInstance());
            reveal.setImageDrawable(icon(show?R.drawable.ic_hide:R.drawable.ic_eye,muted));
            reveal.setContentDescription(show?"Скрыть ссылку":"Показать ссылку");
            link.setSelection(link.length());
        });
        gap(profile,10);
        LinearLayout imports=row(profile);
        paste=button(imports,"Вставить",this::pasteProfile);equal(paste);style(paste,ink,surface,line,10);
        paste.setContentDescription("Вставить из буфера обмена");
        paste.setCompoundDrawablesWithIntrinsicBounds(icon(R.drawable.ic_clipboard,accent),null,null,null);
        gap(imports,10);
        qr=button(imports,"QR-код",this::scanProfile);equal(qr);style(qr,ink,surface,line,10);
        qr.setContentDescription("Сканировать QR-код");
        qr.setCompoundDrawablesWithIntrinsicBounds(icon(R.drawable.ic_qr,accent),null,null,null);
        error=text(profile,"",14,red);error.setPadding(0,dp(8),0,0);
        error.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        meta=text(profile,"",14,muted);meta.setPadding(0,dp(10),0,0);
        update=button(profile,"Обновить подписку",()->{
            if(validProfile(source()))fetch(false);else promptProfile();
        });style(update,ink,surface,line,10);
        ((LinearLayout.LayoutParams)update.getLayoutParams()).topMargin=dp(10);

        LinearLayout routing=card(settings);title(routing,"Маршрутизация",18);gap(routing,6);
        RadioGroup modes=new RadioGroup(this);all=new RadioButton(this);selected=new RadioButton(this);
        all.setId(View.generateViewId());selected.setId(View.generateViewId());all.setText("Все приложения");selected.setText("Только выбранные приложения");
        for(RadioButton b:new RadioButton[]{all,selected}){b.setMinHeight(dp(48));b.setTextSize(15);modes.addView(b);}
        modes.check(prefs.getBoolean("selected",false)?selected.getId():all.getId());routing.addView(modes);apps=button(routing,"",this::chooseApps);
        style(apps,ink,surface,line,10);
        apps.setCompoundDrawablesWithIntrinsicBounds(icon(R.drawable.ic_route,accent),null,null,null);
        modes.setOnCheckedChangeListener((g,id)->{prefs.edit().putBoolean("selected",selected.isChecked()).apply();refreshApps();});refreshApps();

        LinearLayout tiles=card(settings);tiles.setPadding(dp(16),dp(2),dp(16),dp(2));
        shortcut(tiles,"Быстрые настройки",R.drawable.ic_tile,this::addTile).setText("Добавить плитку в шторку");

        LinearLayout releases=card(settings);title(releases,"Обновления",18);
        updateInfo=text(releases,"",14,muted);updateInfo.setPadding(0,dp(8),0,dp(12));
        updateInfo.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        appUpdate=button(releases,"",this::updateApp);
    }
    private void addTile(){
        String resize="Расширьте плитку в редакторе шторки, чтобы видеть сервер и скорость.";
        String help="Добавьте ViviTune в быстрые настройки. "+resize;
        if(Build.VERSION.SDK_INT<33){
            new AlertDialog.Builder(this).setTitle("Плитка ViviTune").setMessage(help).setPositiveButton("Понятно",null).show();
            return;
        }
        getSystemService(StatusBarManager.class).requestAddTileService(new ComponentName(this,VpnTile.class),
                "ViviTune",Icon.createWithResource(this,R.drawable.ic_tile),getMainExecutor(),result->{
            if(result==StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_NOT_ADDED)return;
            String message=result==StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ADDED?"Плитка добавлена. "+resize:
                    result==StatusBarManager.TILE_ADD_REQUEST_RESULT_TILE_ALREADY_ADDED?"Плитка уже в шторке. "+resize:help;
            Toast.makeText(this,message,Toast.LENGTH_LONG).show();
        });
    }
    private void buildServers(LinearLayout pages,Bundle state){
        empty=card(pages);title(empty,"Серверы",22);gap(empty,8);
        text(empty,"Добавьте подписку в настройках, чтобы выбирать и проверять серверы.",15,muted);
        gap(empty,12);button(empty,"Открыть настройки",()->tab(SETTINGS));
        servers=column();pages.addView(servers);title(servers,"Серверы",26);gap(servers,16);
        LinearLayout controls=card(servers);
        fastest=new Switch(this);fastest.setText("Самый быстрый сервер");fastest.setTextSize(16);fastest.setTextColor(ink);
        fastest.setMinHeight(dp(48));fastest.setChecked(prefs.getBoolean("fastest",false));controls.addView(fastest);
        fastest.setOnCheckedChangeListener((b,on)->{
            prefs.edit().putBoolean("fastest",on).apply();
            ServerSession ss=TunnelService.servers();
            if(on&&ss!=null)ss.scan(false,"");
            else if(!on&&ss!=null){ServerScan check=ss.scan;if(check!=null&&!check.manual)check.cancel();}
            renderProfile();
        });
        TextView hint=text(controls,"Автовыбор учитывает только отмеченные серверы с ответом по HTTPS.",14,muted);
        hint.setPadding(0,0,0,dp(14));
        ping=button(controls,"Проверить все серверы",this::probeServers);
        style(ping,ink,surface,line,10);
        mobileOnly=state!=null&&state.getBoolean("mobileOnly");
        LinearLayout filters=row(servers);filters.setBackground(shape(surface,surface,12));
        filters.setPadding(dp(4),dp(4),dp(4),dp(4));
        allServers=button(filters,"",()->{mobileOnly=false;renderProfile();});equal(allServers);
        mobileServers=button(filters,"",()->{mobileOnly=true;renderProfile();});equal(mobileServers);
        summary=text(servers,"",14,muted);summary.setPadding(dp(2),dp(12),0,0);
        gap(servers,12);list=card(servers);list.setPadding(dp(10),dp(2),dp(10),dp(2));
    }
    private String available(){
        return version.equals(prefs.getString("appInstalled",""))?prefs.getString("appLatest",""):"";
    }
    private void renderUpdates(){
        String latest=available();
        boolean ready=!latest.isEmpty();
        String error=prefs.getString("appError","");
        long checked=prefs.getLong("appChecked",0);
        String label=ready?"Обновить":"v"+version.replace("-preview","");
        versionButton.setText(label);versionButton.setContentDescription(ready?"Доступно обновление "+latest:"Версия и обновления");
        versionButton.setCompoundDrawablesWithIntrinsicBounds(icon(ready?R.drawable.ic_download:R.drawable.ic_refresh,ready?accent:muted),null,null,null);
        style(versionButton,ready?accent:muted,bg,bg,10);
        String state=ready?"Доступна версия "+latest:"Новых версий нет";
        if(!error.isEmpty())state=error;
        else if(checked==0||checking)state="Проверяем GitHub…";
        else state+=" · "+(System.currentTimeMillis()-checked<60000?"только что":
            android.text.format.DateUtils.getRelativeTimeSpanString(checked,System.currentTimeMillis(),60000));
        updateInfo.setText("ViviTune "+version+" · GitHub\n"+state);
        appUpdate.setText(downloading?"Загрузка и проверка APK…":checking?"Проверка…":ready?"Обновить до "+latest:"Проверить обновления");
        appUpdate.setEnabled(!downloading&&!checking);
        style(appUpdate,ready?accent:ink,surface,ready?accent:line,10);
    }
    private void updateApp(){
        if(checking||downloading)return;
        String next=available();
        if(next.isEmpty()){
            checking=true;renderUpdates();
            UpdateJob.worker.execute(()->{
                UpdateJob.check(getApplicationContext());
                runOnUiThread(()->{if(!isDestroyed()){checking=false;renderUpdates();}});
            });
            return;
        }
        if(TunnelService.isRunning()){
            Toast.makeText(this,"Перед установкой отключите VPN",Toast.LENGTH_LONG).show();
            return;
        }
        if(!getPackageManager().canRequestPackageInstalls()){
            new AlertDialog.Builder(this).setTitle("Установка обновления")
                .setMessage("Разрешите ViviTune устанавливать приложения из этого источника. Android отдельно попросит подтвердить установку APK.")
                .setNegativeButton("Отмена",null).setPositiveButton("Открыть настройки",(dialog,which)->{
                    try{startActivityForResult(new Intent(android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                            Uri.parse("package:"+getPackageName())),2);}
                    catch(ActivityNotFoundException e){updateInfo.setText("Откройте настройки установки приложений для ViviTune");}
                }).show();
            return;
        }
        pendingBeforeConnect++;
        downloading=true;renderUpdates();refreshStatus();
        UpdateJob.worker.execute(()->{
            Intent install=null;
            String message="";
            try{install=UpdateApk.download(getApplicationContext(),next);}
            catch(Exception e){
                message=e.getMessage()==null?"Не удалось получить обновление":e.getMessage();
                UpdateJob.check(getApplicationContext());
            }
            final Intent apk=install;
            final String result=message;
            runOnUiThread(()->{
                pendingBeforeConnect--;
                if(isDestroyed()||isFinishing())return;
                downloading=false;renderUpdates();refreshStatus();
                if(apk==null){updateInfo.setText(result);return;}
                if(!hasWindowFocus()||TunnelService.isRunning()){
                    updateInfo.setText("Для установки нажмите «Обновить» ещё раз");return;
                }
                try{startActivity(apk);}
                catch(ActivityNotFoundException|SecurityException e){updateInfo.setText("Не удалось открыть установщик Android");}
            });
        });
    }
    private void promptProfile(){
        tab(SETTINGS);
        link.requestFocus();
        link.setSelection(link.length());
        error.setTextColor(source().isEmpty()?muted:red);
        error.setText(PROFILE_HINT);
        error.setVisibility(View.VISIBLE);
        scroll.scrollTo(0,0);
    }
    private void pasteProfile(){
        ClipData clip=getSystemService(android.content.ClipboardManager.class).getPrimaryClip();
        String text="";
        if(clip!=null&&clip.getItemCount()>0){
            ClipData.Item item=clip.getItemAt(0);
            if(item.getText()!=null)text=item.getText().toString();
            else if(item.getUri()!=null)text=item.getUri().toString();
        }
        importProfile(text);
    }
    private void scanProfile(){
        if(checkSelfPermission(android.Manifest.permission.CAMERA)==PackageManager.PERMISSION_GRANTED){
            startActivityForResult(new Intent(this,QrActivity.class),SCAN_QR);
        }else requestPermissions(new String[]{android.Manifest.permission.CAMERA},SCAN_QR);
    }
    @Override public void onRequestPermissionsResult(int code,String[] permissions,int[] results){
        super.onRequestPermissionsResult(code,permissions,results);
        if(code!=SCAN_QR)return;
        if(results.length>0&&results[0]==PackageManager.PERMISSION_GRANTED)scanProfile();
        else Toast.makeText(this,"Для сканирования QR-кода разрешите доступ к камере в настройках ViviTune",Toast.LENGTH_LONG).show();
    }
    static boolean validProfile(String value){
        if(value.isEmpty()||value.length()>16384||value.contains("\n")||value.contains("\r"))return false;
        try{
            if(value.startsWith("vless://")){Engine.decode(value);return true;}
            if(!value.startsWith("https://")&&!value.startsWith("http://"))return false;
            java.net.URI uri=new java.net.URI(value);
            return uri.getHost()!=null&&uri.getPort()<=65535&&uri.getPort()!=0;
        }catch(Exception e){return false;}
    }
    private void importProfile(String text){
        if(!link.isEnabled()||TunnelService.isRunning())return;
        String value=text==null?"":text.trim();
        if(!validProfile(value)){
            error.setTextColor(red);
            error.setText(value.isEmpty()?"В буфере обмена нет ссылки":"Не удалось распознать ссылку VLESS или адрес подписки");
            error.setVisibility(View.VISIBLE);
            return;
        }
        if(link.getTransformationMethod()==null)reveal.performClick();
        link.setText(value);
        link.setSelection(link.length());
        prefs.edit().putString("link",value).apply();
        Toast.makeText(this,subscription()?"Адрес подписки добавлен":"Ссылка VLESS добавлена",Toast.LENGTH_SHORT).show();
    }
    private String source(){return link.getText().toString().trim();}
    private boolean subscription(){String s=source();return s.startsWith("http://")||s.startsWith("https://");}
    private boolean cached(){return subscription()&&source().equals(prefs.getString("cacheUrl",""))&&cache.optJSONArray("servers")!=null;}
    private void refreshApps(){route.setText(selected.isChecked()?"Выбрано приложений · "+packages.size():"Все приложения");apps.setVisibility(selected.isChecked()?View.VISIBLE:View.GONE);apps.setText("Выбрать приложения · "+packages.size());}
    static boolean matchesApp(String label, String name, String query) {
        return label.toLowerCase(Locale.ROOT).contains(query) || name.toLowerCase(Locale.ROOT).contains(query);
    }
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
        Set<String> draft = new HashSet<>(packages);
        draft.retainAll(labels.keySet());
        Dialog dialog = new Dialog(this, R.style.ViviTheme);
        dialog.getWindow().setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_STATE_ALWAYS_HIDDEN
                | WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE);
        LinearLayout root = column();
        root.setFitsSystemWindows(true);
        root.setFocusableInTouchMode(true);
        LinearLayout content = column();
        content.setPadding(dp(18), dp(18), dp(18), dp(14));
        root.addView(content, -1, -1);
        title(content, "Приложения через VPN", 24);
        gap(content, 16);
        EditText search = new EditText(this);
        search.setSingleLine(true);
        search.setHint("Поиск по названию или пакету");
        search.setHintTextColor(muted);
        search.setTextColor(ink);
        search.setTextSize(15);
        search.setBackground(shape(surface, line, 10));
        search.setCompoundDrawablesWithIntrinsicBounds(icon(R.drawable.ic_search, muted), null, null, null);
        search.setCompoundDrawablePadding(dp(10));
        search.setPadding(dp(12), dp(10), dp(12), dp(10));
        search.setMinHeight(dp(48));
        content.addView(search);
        gap(content, 14);
        LinearLayout panel = card(content);
        panel.setPadding(dp(12), dp(4), dp(12), dp(4));
        LinearLayout.LayoutParams lp = (LinearLayout.LayoutParams) panel.getLayoutParams();
        lp.height = 0;
        lp.weight = 1;
        LinearLayout header = row(panel);
        header.setPadding(dp(4), dp(10), dp(4), dp(12));
        TextView total = text(header, "На устройстве · " + names.size(), 14, muted);
        equal(total);
        TextView count = text(header, "Выбрано · " + draft.size(), 14, aqua);
        count.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        rule(panel);
        ListView results = new ListView(this);
        results.setDivider(new ColorDrawable(line));
        results.setDividerHeight(1);
        panel.addView(results, -1, -1);
        TextView none = text(panel, "Приложения не найдены", 15, muted);
        none.setGravity(Gravity.CENTER);
        none.setLayoutParams(new LinearLayout.LayoutParams(-1, -1));
        results.setEmptyView(none);
        List<String> shown = new ArrayList<>(names);
        ArrayAdapter<String> adapter = new ArrayAdapter<String>(this, android.R.layout.simple_list_item_multiple_choice, shown) {
            @Override public View getView(int position, View recycled, ViewGroup parent) {
                CheckedTextView item = (CheckedTextView) super.getView(position, recycled, parent);
                if (recycled == null) {
                    item.setLayoutParams(new AbsListView.LayoutParams(-1, -2));
                    item.setMinHeight(dp(68));
                    item.setPadding(dp(4), dp(10), dp(4), dp(10));
                    item.setCompoundDrawablePadding(dp(12));
                    item.setTextColor(ink);
                    item.setTextSize(16);
                    item.setMaxLines(2);
                    item.setEllipsize(TextUtils.TruncateAt.END);
                }
                String name = getItem(position);
                Drawable appIcon;
                try { appIcon = pm.getApplicationIcon(name); }
                catch (PackageManager.NameNotFoundException e) { appIcon = pm.getDefaultActivityIcon(); }
                appIcon.setBounds(0, 0, dp(38), dp(38));
                item.setCompoundDrawablesRelative(appIcon, null, null, null);
                SpannableString caption = new SpannableString(labels.get(name) + "\n" + name);
                int start = caption.length() - name.length();
                caption.setSpan(new ForegroundColorSpan(muted), start, caption.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                caption.setSpan(new RelativeSizeSpan(0.8f), start, caption.length(), Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
                item.setText(caption);
                item.setChecked(draft.contains(name));
                return item;
            }
        };
        results.setAdapter(adapter);
        results.setOnItemClickListener((parent, view, position, id) -> {
            String name = shown.get(position);
            if (!draft.remove(name)) draft.add(name);
            ((CheckedTextView) view).setChecked(draft.contains(name));
            count.setText("Выбрано · " + draft.size());
        });
        search.addTextChangedListener(new TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) {}
            public void afterTextChanged(Editable s) {}
            public void onTextChanged(CharSequence s, int start, int before, int count) {
                String query = s.toString().trim().toLowerCase(Locale.ROOT);
                shown.clear();
                for (String name : names) if (matchesApp(labels.get(name), name, query)) shown.add(name);
                total.setText((query.isEmpty() ? "На устройстве · " : "Найдено · ") + shown.size());
                adapter.notifyDataSetChanged();
                results.setSelection(0);
            }
        });
        LinearLayout actions = row(content);
        equal(button(actions, "Отмена", dialog::dismiss));
        gap(actions, 12);
        Button save = button(actions, "Сохранить", () -> {
            packages = draft;
            prefs.edit().putStringSet("packages", new HashSet<>(packages)).apply();
            refreshApps();
            dialog.dismiss();
        });
        equal(save);
        style(save, bg, accent, accent, 10);
        dialog.setContentView(root);
        dialog.show();
    }

    private ServerScan currentScan(){
        ServerSession ss=TunnelService.servers();
        return ss==null?offline:ss.scan;
    }
    private void updateProgress(){
        ServerScan check=currentScan();
        String label=check==null?"Проверить все серверы":check.cancelled?"Остановка…":check.progress+" · Стоп";
        if(!label.contentEquals(ping.getText()))ping.setText(label);
        ping.setEnabled(!loading&&(check==null||!check.cancelled)&&(!TunnelService.isRunning()||TunnelService.servers()!=null));
    }
    private void probeServers(){
        ServerScan check=currentScan();
        if(check!=null){check.cancel();updateProgress();return;}
        if(!cached()||loading)return;
        ServerSession ss=TunnelService.servers();
        if(ss!=null){ss.scan(true,"");updateProgress();return;}
        if(TunnelService.isRunning())return;
        JSONArray rows=cache.optJSONArray("servers");if(rows==null)return;
        ServerScan task=new ServerScan(prefs,true);
        pendingBeforeConnect++;
        offline=task;refreshStatus();
        DOWNLOAD.execute(()->{
            boolean ok=true;
            try{task.run(rows,null,ServerScan.overrides(prefs),"");}
            catch(Exception e){ok=false;}
            boolean success=ok;
            runOnUiThread(()->{
                pendingBeforeConnect--;
                if(isDestroyed()||isFinishing())return;
                offline=null;
                if(success){
                    SharedPreferences.Editor edit=task.results(prefs);
                    if(!task.cancelled&&!task.best.isEmpty()&&prefs.getBoolean("fastest",false))edit.putString("chosen",task.best);
                    edit.apply();
                }else error.setText("Не удалось проверить серверы");
                refreshStatus();
            });
        });
    }
    private void fetch(boolean forConnection){
        if(loading||offline!=null||!subscription()||TunnelService.isRunning())return;
        JSONObject chosen=cached()?ServerScan.initial(cache.optJSONArray("servers"),prefs,fastest.isChecked()):null;
        final String url=source(),via=chosen==null?"":chosen.optString("out");
        pendingBeforeConnect++;
        loading=true;error.setText("");prefs.edit().putString("link",url).apply();refreshStatus();
        DOWNLOAD.execute(()->{
            JSONObject parsed=null;String failure="";
            try{parsed=new JSONObject(Engine.fetchSubscription(url,via));}
            catch(Exception e){failure=e.getMessage()==null?"Подписка недоступна":e.getMessage();}
            final JSONObject result=parsed;final String message=failure;
            runOnUiThread(()->{
                pendingBeforeConnect--;
                if(isDestroyed()||isFinishing())return;
                loading=false;
                if(url.equals(source())){
                    if(result!=null){
                        cache=result;
                        SharedPreferences.Editor edit=prefs.edit();
                        if(!url.equals(prefs.getString("cacheUrl","")))edit.remove("autoOverrides").remove("chosen");
                        edit.putString("cache",result.toString()).putString("cacheUrl",url)
                            .putLong("fetched",System.currentTimeMillis()).remove("delays").remove("tcp").remove("serverNotice").apply();
                        retryAt=0;
                    }else{
                        retryAt=SystemClock.elapsedRealtime()+TimeUnit.MINUTES.toMillis(5);
                        error.setText(message+(cached()?" · Сохранён предыдущий список":""));
                    }
                }
                refreshStatus();
                if(forConnection&&url.equals(source())){if(cached())authorize();else tab(SETTINGS);}
            });
        });
    }
    private void filterButton(Button button,String label,int count,boolean selected){
        button.setText(label+" · "+count);
        button.setSelected(selected);button.setEnabled(count>0);
        style(button,selected?accent:count>0?ink:muted,selected?card:surface,selected?line:surface,9);
    }
    private void renderProfile(){
        boolean sub=subscription(),has=cached(),active=TunnelService.isRunning();
        update.setVisibility(sub?View.VISIBLE:View.GONE);update.setEnabled(!active&&!loading&&offline==null);
        update.setText(loading?"Обновление…":"Обновить подписку");error.setVisibility(error.length()>0?View.VISIBLE:View.GONE);
        error.setTextColor(source().isEmpty()&&PROFILE_HINT.contentEquals(error.getText())?muted:red);
        meta.setVisibility(has?View.VISIBLE:View.GONE);servers.setVisibility(page==SERVERS&&has?View.VISIBLE:View.GONE);
        empty.setVisibility(page==SERVERS&&!has?View.VISIBLE:View.GONE);
        fastest.setEnabled(!loading);updateProgress();
        list.removeAllViews();if(!has){detail.setText(source().isEmpty()?"Добавьте профиль в настройках":sub?"Подписка":"VLESS");return;}
        JSONArray rows=cache.optJSONArray("servers");
        JSONObject chosen=ServerScan.initial(rows,prefs,!active&&fastest.isChecked());
        detail.setText(chosen==null?"Отметьте серверы для автовыбора":chosen.optString("name"));
        String notice=prefs.getString("serverNotice","");
        if(active&&!notice.isEmpty()){
            SpannableString health=new SpannableString(notice);
            health.setSpan(new ForegroundColorSpan(notice.startsWith("HTTPS ")?aqua:warning),0,health.length(),0);
            health.setSpan(new RelativeSizeSpan(0.88f),0,health.length(),0);
            detail.append("\n");detail.append(health);
        }
        if(page==HOME)return;
        String info=cache.optString("title","");if(info.isEmpty())info="Подписка";
        long total=cache.optLong("total"),used=cache.optLong("used"),expiry=cache.optLong("expire");
        if(used>0||total>0)info+=" · "+size(used)+(total>0?" / "+size(total):"");
        if(expiry>0&&expiry<=253402300799L){
            info+=" · до "+android.text.format.DateFormat.getDateFormat(this).format(new Date(expiry*1000));
            if(expiry*1000<System.currentTimeMillis())info+=" (срок по данным подписки истёк)";
        }
        meta.setText(info);
        if(page!=SERVERS)return;
        JSONObject delays=ServerScan.read(prefs,"delays"),tcp=ServerScan.read(prefs,"tcp");
        Set<String> overrides=ServerScan.overrides(prefs);
        List<JSONObject> display=new ArrayList<>();
        int mobileCount=0;
        for(int i=0;i<rows.length();i++){
            JSONObject row=rows.optJSONObject(i);
            if(row==null)continue;
            display.add(row);
            if(ServerScan.mobile(row.optString("name")))mobileCount++;
        }
        if(mobileCount==0)mobileOnly=false;
        filterButton(allServers,"Все серверы",display.size(),!mobileOnly);
        filterButton(mobileServers,"Мобильные",mobileCount,mobileOnly);
        if(mobileOnly)display.removeIf(row->!ServerScan.mobile(row.optString("name")));
        int replies=0,checked=0;
        display.sort(Comparator.comparingInt(row->{
            int ms=delays.optInt(row.optString("key"),0);
            return ms>0?ms:Integer.MAX_VALUE;
        }));
        for(JSONObject r:display){
            String key=r.optString("key"),label=r.optString("name");
            boolean ok=r.has("out");RadioButton b=new RadioButton(this);b.setChecked(r==chosen);
            SpannableStringBuilder caption=new SpannableStringBuilder(label);
            if(!ok)caption.append(" · не поддерживается");
            else if(delays.has(key)){
                checked++;
                if(delays.optInt(key)>0)replies++;
                caption.append("\n");
                if(tcp.has(key)){appendDelay(caption,"TCP",tcp.optInt(key));caption.append("  ·  ");}
                appendDelay(caption,"HTTPS",delays.optInt(key));
            }
            if(list.getChildCount()>0)rule(list);
            LinearLayout line=row(list);
            b.setText(caption);b.setTextSize(15);b.setMinHeight(dp(68));b.setPadding(dp(6),dp(10),dp(4),dp(10));b.setEnabled(ok&&!loading&&(!active||TunnelService.servers()!=null));
            line.addView(b);equal(b);
            b.setOnClickListener(v->{
                ServerSession ss=TunnelService.servers();
                if(ss!=null)ss.pick(key);
                else if(!TunnelService.isRunning()){
                    if(offline!=null)offline.cancel();
                    if(!ServerScan.eligible(label,key,overrides))fastest.setChecked(false);
                    prefs.edit().putString("chosen",key).apply();
                }
                renderProfile();
            });
            if(ok){
                CheckBox auto=new CheckBox(this);auto.setText("Авто");auto.setTextColor(muted);auto.setTextSize(13);auto.setContentDescription("Автовыбор, "+label);
                auto.setMinHeight(dp(48));auto.setEnabled(!loading);line.addView(auto);
                auto.setChecked(ServerScan.eligible(label,key,overrides));
                auto.setOnCheckedChangeListener((view,on)->{
                    ServerScan check=currentScan();if(check!=null)check.cancel();
                    Set<String> changed=new HashSet<>(ServerScan.overrides(prefs));
                    if(!changed.remove(key))changed.add(key);
                    prefs.edit().putStringSet("autoOverrides",changed).apply();
                    renderProfile();
                });
            }
        }
        summary.setVisibility(checked>0?View.VISIBLE:View.GONE);
        summary.setText("Отвечают по HTTPS — "+replies+" из "+checked+" проверенных");
    }
    private void appendDelay(SpannableStringBuilder caption,String type,int ms){
        int start=caption.length();
        caption.append(type).append(ms>0?" "+ms+" мс":" —");
        int color=ms<=0?red:ms>500?warning:type.equals("TCP")?muted:aqua;
        caption.setSpan(new ForegroundColorSpan(color),start,caption.length(),Spanned.SPAN_EXCLUSIVE_EXCLUSIVE);
    }
    private void connect(){
        if(!validProfile(source())){promptProfile();return;}
        if(selected.isChecked()&&packages.isEmpty()){tab(SETTINGS);chooseApps();return;}
        prefs.edit().putString("link",source()).apply();
        if(subscription()){
            boolean stale=System.currentTimeMillis()-prefs.getLong("fetched",0)>=cache.optLong("hours",12)*3600000L;
            if(!cached()||(stale&&SystemClock.elapsedRealtime()>=retryAt)){fetch(true);return;}
        }
        authorize();
    }
    private void authorize(){
        if(cached()&&ServerScan.initial(cache.optJSONArray("servers"),prefs,fastest.isChecked())==null){
            error.setText("Отметьте хотя бы один сервер для автовыбора или отключите его.");
            tab(SETTINGS);renderProfile();return;
        }
        Intent p=VpnService.prepare(this);if(p==null)startTunnel();else startActivityForResult(p,1);}
    private void startTunnel(){TunnelService.setEnabled(this,true);tab(HOME);}
    @Override protected void onActivityResult(int r,int result,Intent data){super.onActivityResult(r,result,data);if(r==1&&result==RESULT_OK)startTunnel();
        if(r==SCAN_QR&&result==RESULT_OK&&data!=null)importProfile(data.getStringExtra(Intent.EXTRA_TEXT));
        if(r==2&&getPackageManager().canRequestPackageInstalls()&&!available().isEmpty())updateApp();}
    @Override protected void onDestroy(){if(offline!=null)offline.cancel();super.onDestroy();}
    @Override protected void onSaveInstanceState(Bundle b){super.onSaveInstanceState(b);b.putInt("page",page);b.putBoolean("mobileOnly",mobileOnly);}
    @Override protected void onStart(){super.onStart();prefs.registerOnSharedPreferenceChangeListener(this);refreshStatus();renderUpdates();timer.post(stats);}
    @Override protected void onStop(){timer.removeCallbacks(stats);prefs.unregisterOnSharedPreferenceChangeListener(this);super.onStop();}
    @Override protected void onPause(){prefs.edit().putString("link",source()).apply();super.onPause();}
    @Override public void onSharedPreferenceChanged(SharedPreferences p,String k){
        if("status".equals(k))refreshStatus();
        else if("appLatest".equals(k)||"appChecked".equals(k)||"appError".equals(k))renderUpdates();
        else if("serverNotice".equals(k)){if(page==HOME)refreshStatus();}
        else if("tcp".equals(k)||"delays".equals(k)||"chosen".equals(k))renderProfile();
    }
    private void refreshStatus(){
        boolean active=TunnelService.isRunning();String s=prefs.getString("status","Отключено");
        if(!active&&Arrays.asList("Подключено","Подключение…","Отключение…").contains(s))s="Отключено";
        String notice=prefs.getString("serverNotice","");
        boolean failed=active&&"Подключено".equals(s)&&(notice.startsWith("Нет ответа")||notice.equals("Сервер не отвечает"));
        status.setText(loading?"Обновление подписки…":offline!=null?"Проверка серверов…":failed?"VPN активен":s);
        status.setTextColor(failed?warning:ink);
        chart.setVisibility(active?View.VISIBLE:View.GONE);
        power.setEnabled(!loading&&!downloading&&offline==null);power.setSelected(active);power.invalidate();
        subtitle.setVisibility(loading||offline!=null?View.GONE:View.VISIBLE);power.setContentDescription(active?"Отключить":"Подключить");
        link.setEnabled(!active&&!loading&&offline==null);paste.setEnabled(link.isEnabled());qr.setEnabled(link.isEnabled());
        all.setEnabled(!active);selected.setEnabled(!active);apps.setEnabled(!active);renderProfile();
    }
}
