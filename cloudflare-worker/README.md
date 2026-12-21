# חיבור חיפוש הרבנים של קול הרב דרך Cloudflare Worker

השרת הזה מחזיק את מפתח YouTube API בצד השרת. **לא מכניסים את המפתח ל־APK ולא מעלים אותו ל־GitHub.**

## פריסה

1. פתח חשבון Cloudflare והיכנס ל־Workers & Pages.
2. צור Worker חדש בשם `kol-harav-rabbi-search`.
3. העלה/העתק את תוכן `src/index.js` לפרויקט ה־Worker, או פרוס את התיקייה הזו באמצעות Wrangler.
4. הגדר Secret בשם `YOUTUBE_API_KEY` עם מפתח YouTube Data API v3 שלך:
   ```bash
   npx wrangler secret put YOUTUBE_API_KEY
   ```
   הדבק את המפתח בחלון הסודי של Wrangler בלבד. אין לשלוח אותו בצ'אט ואין לשמור אותו בקוד.
5. פרוס:
   ```bash
   npx wrangler deploy
   ```
6. העתק את כתובת ה־Worker (למשל `https://kol-harav-rabbi-search.<account>.workers.dev`) והדבק אותה באפליקציה: הגדרות ← שירות חיפוש רבנים ← Cloudflare.

## בדיקה

פתח בדפדפן:
`https://YOUR-WORKER-URL/?q=%D7%94%D7%A8%D7%91%20%D7%99%D7%92%D7%90%D7%9C%20%D7%9B%D7%94%D7%9F`

תשובה תקינה היא JSON עם `ok: true` ועם `items`. כל פריט חייב לכלול `channelName`, `channelId`, ו־`countryCode: "IL"`.

השרת משתמש ב־YouTube Data API הרשמי. Cloudflare Workers אינו מבטל את מכסת YouTube. ערוץ ללא מדינה מפורשת `IL`, או שם שאינו מתחיל ב־`הרב`, לא יוחזר.
