package ai.antigem.ui.accountshub

import android.content.Context
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp

/**
 * Quick-Start + FAQ for Accounts Hub, with a বাংলা / English toggle.
 * Each language mode is pure: Bengali mode shows Bengali text only (provider
 * names like WhatsApp stay as proper names), English mode English only.
 * Limits are stated honestly — nothing here promises bypassing any
 * provider's rules, limits or sign-in checks.
 */
private data class HubHelpText(
    val title: String,
    val quickStartTitle: String,
    val quickStartSteps: List<String>,
    val faqTitle: String,
    val faq: List<Pair<String, String>>,
    val limitsTitle: String,
    val limits: List<String>
)

private val HELP_EN = HubHelpText(
    title = "Accounts Hub help",
    quickStartTitle = "Quick start",
    quickStartSteps = listOf(
        "1. Tap \"Add account\" under a provider and give it a name you will recognise.",
        "2. Sign in on the provider's own page that opens. IDM never sees or stores your password.",
        "3. Add another account of the same or a different provider; each keeps its own separate sign-in.",
        "4. Tick 2–4 accounts and tap Compare to see them side by side. \"Fill prompt\" only types your text into the box — you review it and press send yourself.",
        "5. Optional: set a PIN lock, sort accounts into Work / Personal / Research / Other, and turn on Desktop Mode if a site shows a cut-down mobile page."
    ),
    faqTitle = "Common questions",
    faq = listOf(
        "Are my accounts really separate?" to
            "Yes, when your phone's WebView supports isolated profiles: each account gets its own cookies and storage, so signing in to one does not sign in to another. If your WebView is too old, the hub says so plainly instead of pretending.",
        "Does IDM store my passwords?" to
            "No. You always sign in on the provider's own page inside the account's window. The hub only remembers the account names you typed and which provider each belongs to.",
        "How do WhatsApp Web and Telegram Web sign in?" to
            "On their own pages: WhatsApp shows a QR code to scan with your phone, Telegram asks for your number and a code there. Desktop Mode is on by default for WhatsApp because it refuses mobile browsers.",
        "What does sync copy to another phone?" to
            "Only the account list (names, providers, categories) and your notebook/templates. Cookies, sessions and passwords never sync, so you sign in again on the new phone.",
        "I forgot my PIN. What now?" to
            "The PIN only locks this screen on this phone. Clearing the app's data in Android settings removes it — but that also removes your saved account list and sign-ins on this phone.",
        "Why does a provider ask me to verify again?" to
            "Providers run their own security checks (new device, unusual activity, expired session). The hub cannot and does not bypass those checks; complete them on the provider's page."
    ),
    limitsTitle = "Honest limits",
    limits = listOf(
        "Each provider's own rules, rate limits and account policies still apply in full. Using several accounts does not remove any limit a provider sets.",
        "No proxy, location or timezone spoofing: accounts connect from your real network, exactly like your browser.",
        "Some sites may block embedded browsers or ask for extra verification. If a provider refuses to load here, use its official app or website.",
        "Compare fills the prompt box only. Nothing is ever sent automatically.",
        "Clearing an account's session signs it out here; it does not delete anything on the provider's side."
    )
)

private val HELP_BN = HubHelpText(
    title = "অ্যাকাউন্টস হাব সহায়তা",
    quickStartTitle = "দ্রুত শুরু",
    quickStartSteps = listOf(
        "১. কোনো সেবার নিচে \"অ্যাকাউন্ট যোগ করুন\" চাপুন এবং চেনা যায় এমন একটি নাম দিন।",
        "২. খোলা পেজে ওই সেবার নিজের পেজেই সাইন ইন করুন। আপনার পাসওয়ার্ড এই অ্যাপ কখনো দেখে না বা সংরক্ষণ করে না।",
        "৩. একই বা অন্য সেবার আরেকটি অ্যাকাউন্ট যোগ করুন; প্রতিটির সাইন ইন আলাদা থাকবে।",
        "৪. ২–৪টি অ্যাকাউন্টে টিক দিয়ে তুলনা চাপলে পাশাপাশি দেখা যাবে। লেখা বসানো বোতাম শুধু লেখাটি বাক্সে বসায় — দেখে নিয়ে পাঠানোর বোতাম আপনাকেই চাপতে হবে।",
        "৫. চাইলে পিন তালা দিন, অ্যাকাউন্টগুলো কাজ / ব্যক্তিগত / গবেষণা / অন্যান্য ভাগে সাজান, আর কোনো সাইট ছোট মোবাইল পেজ দেখালে ডেস্কটপ মোড চালু করুন।"
    ),
    faqTitle = "সাধারণ প্রশ্ন",
    faq = listOf(
        "আমার অ্যাকাউন্টগুলো কি সত্যিই আলাদা থাকে?" to
            "হ্যাঁ, আপনার ফোনের ওয়েবভিউ আলাদা প্রোফাইল সমর্থন করলে প্রতিটি অ্যাকাউন্টের কুকি ও তথ্য আলাদা থাকে, তাই একটিতে সাইন ইন করলে অন্যটিতে হয় না। ওয়েবভিউ পুরনো হলে হাব সেটা স্পষ্টভাবে জানিয়ে দেয়, ভান করে না।",
        "এই অ্যাপ কি আমার পাসওয়ার্ড সংরক্ষণ করে?" to
            "না। আপনি সবসময় ওই সেবার নিজের পেজেই সাইন ইন করেন। হাব শুধু আপনার দেওয়া অ্যাকাউন্টের নাম আর কোন সেবার অ্যাকাউন্ট তা মনে রাখে।",
        "হোয়াটসঅ্যাপ ওয়েব আর টেলিগ্রাম ওয়েবে সাইন ইন কীভাবে হয়?" to
            "তাদের নিজের পেজেই: হোয়াটসঅ্যাপ ফোন দিয়ে স্ক্যান করার জন্য একটি কোড দেখায়, টেলিগ্রাম সেখানেই নম্বর ও কোড চায়। হোয়াটসঅ্যাপ মোবাইল ব্রাউজার নেয় না বলে সেখানে ডেস্কটপ মোড আগে থেকেই চালু থাকে।",
        "অন্য ফোনে সিঙ্ক করলে কী কী যায়?" to
            "শুধু অ্যাকাউন্টের তালিকা (নাম, সেবা, ভাগ) আর আপনার নোটবুক/টেমপ্লেট। কুকি, সেশন বা পাসওয়ার্ড কখনো যায় না, তাই নতুন ফোনে আবার সাইন ইন করতে হয়।",
        "পিন ভুলে গেছি। এখন কী হবে?" to
            "পিন শুধু এই ফোনে এই পর্দাটি তালাবদ্ধ রাখে। অ্যান্ড্রয়েড সেটিংস থেকে অ্যাপের তথ্য মুছলে পিন উঠে যাবে — তবে এই ফোনে সংরক্ষিত অ্যাকাউন্টের তালিকা ও সাইন ইনও মুছে যাবে।",
        "কোনো সেবা আবার যাচাই করতে বলে কেন?" to
            "প্রতিটি সেবা নিজের নিরাপত্তা যাচাই চালায় (নতুন যন্ত্র, অস্বাভাবিক কার্যকলাপ, মেয়াদ শেষ সেশন)। হাব সেই যাচাই এড়াতে পারে না এবং এড়ায়ও না; সেবার পেজেই তা সম্পন্ন করুন।"
    ),
    limitsTitle = "সৎ সীমাবদ্ধতা",
    limits = listOf(
        "প্রতিটি সেবার নিজের নিয়ম, ব্যবহারের সীমা ও অ্যাকাউন্ট নীতি পুরোপুরি প্রযোজ্য থাকে। একাধিক অ্যাকাউন্ট ব্যবহারে কোনো সেবার বেঁধে দেওয়া সীমা উঠে যায় না।",
        "কোনো প্রক্সি, অবস্থান বা সময়-অঞ্চল লুকানো হয় না: অ্যাকাউন্টগুলো আপনার আসল নেটওয়ার্ক থেকেই যুক্ত হয়, ঠিক আপনার ব্রাউজারের মতো।",
        "কিছু সাইট ভেতরে বসানো ব্রাউজার আটকে দিতে পারে বা বাড়তি যাচাই চাইতে পারে। কোনো সেবা এখানে খুলতে না চাইলে তার অফিসিয়াল অ্যাপ বা ওয়েবসাইট ব্যবহার করুন।",
        "তুলনার লেখা শুধু বাক্সে বসে। কোনো কিছু কখনো নিজে থেকে পাঠানো হয় না।",
        "কোনো অ্যাকাউন্টের সেশন মোছা মানে এখান থেকে সাইন আউট; সেবার দিকে কিছু মুছে যায় না।"
    )
)

/** Help section with persisted বাংলা/English toggle. */
@Composable
fun HubHelpSection(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    var bengali by remember {
        mutableStateOf(
            context.getSharedPreferences("accounts_hub", Context.MODE_PRIVATE)
                .getBoolean("help_bengali", false)
        )
    }
    val text = if (bengali) HELP_BN else HELP_EN
    var openFaq by remember { mutableStateOf(-1) }

    Column(modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text.title,
                Modifier.weight(1f),
                fontWeight = FontWeight.Bold,
                style = MaterialTheme.typography.titleMedium
            )
            TextButton(onClick = {
                bengali = !bengali
                openFaq = -1
                context.getSharedPreferences("accounts_hub", Context.MODE_PRIVATE)
                    .edit().putBoolean("help_bengali", bengali).apply()
            }) { Text(if (bengali) "English" else "বাংলা") }
        }

        Text(text.quickStartTitle, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        text.quickStartSteps.forEach { step ->
            Text(step, Modifier.padding(vertical = 2.dp))
        }

        Spacer(Modifier.height(12.dp))
        Text(text.faqTitle, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        text.faq.forEachIndexed { index, (question, answer) ->
            Card(
                Modifier.fillMaxWidth().padding(vertical = 4.dp)
                    .clickable { openFaq = if (openFaq == index) -1 else index }
            ) {
                Column(Modifier.fillMaxWidth().padding(12.dp)) {
                    Text(
                        question,
                        Modifier.heightIn(min = 24.dp),
                        fontWeight = FontWeight.SemiBold
                    )
                    if (openFaq == index) {
                        Spacer(Modifier.height(4.dp))
                        Text(answer)
                    }
                }
            }
        }

        Spacer(Modifier.height(12.dp))
        Text(text.limitsTitle, fontWeight = FontWeight.SemiBold)
        Spacer(Modifier.height(4.dp))
        text.limits.forEach { limit ->
            Text("•  $limit", Modifier.padding(vertical = 2.dp))
        }
    }
}
