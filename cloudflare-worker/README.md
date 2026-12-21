# חיבור חיפוש הרבנים של קול הרב דרך Cloudflare Worker

השרת מחזיק את מפתח YouTube API בצד השרת. **לא מכניסים את המפתח ל־APK ולא מעלים אותו ל־GitHub.**

## מה נדרש פעם אחת

1. חשבון Cloudflare עם Workers פעיל.
2. מפתח YouTube Data API v3 שבו YouTube Data API מופעל.
3. מגדירים ב־Cloudflare Worker Secret בשם `YOUTUBE_API_KEY` עם המפתח. אפשר דרך Cloudflare Dashboard: Workers & Pages ← בחירת ה־Worker ← Settings ← Variables and Secrets ← Add → Secret. לחלופין:
   ```bash
   npx wrangler secret put YOUTUBE_API_KEY
   ```
4. שומרים את ה־Secret. אין לשלוח את המפתח בצ'אט ואין לשמור אותו בקוד.

## פריסה דרך GitHub Actions

אפשר לפרוס ידנית דרך GitHub:
1. בהגדרות המאגר, מוסיפים שני Repository Secrets:
   - `CLOUDFLARE_API_TOKEN` — טוקן Cloudflare עם הרשאת Workers Scripts Edit לחשבון המתאים.
   - `CLOUDFLARE_ACCOUNT_ID` — מזהה החשבון.
2. פותחים Actions ← Deploy Kol Harav Cloudflare Worker ← Run workflow.
3. ממתינים לסיום מוצלח של שלב Deploy Worker.

אפשר גם לפרוס מקומית מתוך התיקייה הזו:
```bash
npm install --global wrangler
npx wrangler secret put YOUTUBE_API_KEY
npx wrangler deploy
```

## בדיקת השרת

אחרי הפריסה, מעתיקים את כתובת ה־Worker (למשל `https://kol-harav-rabbi-search.<account>.workers.dev`).

בדיקת תקינות:
`https://YOUR-WORKER-URL/health`

תשובה תקינה תכלול `ok: true` ו־`apiKeyConfigured: true`.

בדיקת חיפוש:
`https://YOUR-WORKER-URL/?q=%D7%94%D7%A8%D7%91%20%D7%99%D7%92%D7%90%D7%9C%20%D7%9B%D7%94%D7%9F`

תשובה תקינה היא JSON עם `ok: true` ועם `items`. כל פריט כולל `channelName`, `channelId`, ו־`countryCode: "IL"`.

## חיבור לאפליקציה

בקול הרב: הגדרות ← שירות חיפוש רבנים ← Cloudflare. מדביקים את כתובת ה־Worker בלבד, בלי `/health` ובלי פרמטרים, ושומרים. לאחר מכן עוברים לניהול רבנים ומחפשים שם שמתחיל ב״הרב״.

## כללי סינון ומכסות

השרת משתמש ב־YouTube Data API הרשמי. הוא מחזיר רק ערוצים ששמם מתחיל ב״הרב״ ושמדינת הערוץ שלהם מוגדרת במפורש `IL`. ערוץ ללא מדינה מפורשת נדחה. תוצאות מוצלחות נשמרות במטמון למשך חמש דקות כדי לצמצם קריאות חוזרות.

Cloudflare Workers אינו מבטל את מכסת YouTube API. מכסת YouTube חלה בנפרד, וייתכן שחיפוש ייכשל אם המכסה נוצלה או אם המפתח לא מורשה.
