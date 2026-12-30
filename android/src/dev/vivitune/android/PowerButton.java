package dev.vivitune.android;

import android.content.Context;
import android.graphics.*;
import android.widget.Button;

final class PowerButton extends Button {
    private final Paint pen=new Paint(Paint.ANTI_ALIAS_FLAG);
    private final int line,card,accent,aqua;

    PowerButton(Context context) {
        super(context);
        line=context.getColor(R.color.line);
        card=context.getColor(R.color.card);
        accent=context.getColor(R.color.accent);
        aqua=context.getColor(R.color.aqua);
        setStateListAnimator(null);
        setBackground(null);
        setFocusable(true);
    }

    @Override protected void onDraw(Canvas canvas) {
        int color=isSelected()?aqua:accent;
        canvas.translate(getWidth()/2f,getHeight()/2f);
        float scale=Math.min(getWidth(),getHeight())/184f*(isPressed()?0.96f:1f);
        canvas.scale(scale,scale);
        pen.setStyle(Paint.Style.FILL);
        pen.setColor(card);
        canvas.drawCircle(0,0,66,pen);
        pen.setStyle(Paint.Style.STROKE);
        pen.setStrokeCap(Paint.Cap.ROUND);
        pen.setStrokeWidth(isFocused()?2:1);
        pen.setColor(isFocused()?color:line);
        canvas.drawCircle(0,0,66,pen);
        for(int i=0;i<60;i++){
            boolean major=i%5==0;
            pen.setColor(major?accent:line);
            pen.setStrokeWidth(major?2.2f:1.6f);
            canvas.drawLine(0,-88,0,major?-80:-84,pen);
            canvas.rotate(6);
        }
        pen.setColor(color);
        pen.setStrokeWidth(2.5f);
        canvas.drawArc(-73,-73,73,73,-138,isSelected()?360:96,false,pen);
        pen.setColor(isEnabled()?accent:line);
        pen.setStrokeWidth(5);
        canvas.drawArc(-23,-21,23,25,-52,284,false,pen);
        canvas.drawLine(0,-27,0,0,pen);
    }
}
