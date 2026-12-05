package com.ims.demo;

import java.util.List;
import java.util.Map;

import com.ims.incident.Category;

/** Plausible IT-support text for the demo data: {title, description, resolution note}. Placeholders: {site} {app} {device}. */
final class DemoContent {

	private DemoContent() {
	}

	static final List<String> SITES = List.of("Berlin office", "London HQ", "Austin hub", "Toronto office", "Singapore office",
			"Warehouse B", "Remote - home office", "Madrid office");
	static final List<String> APPS = List.of("Salesforce", "SAP", "Jira", "Confluence", "Outlook", "Teams", "Workday", "Zoom",
			"Tableau", "ServiceNow");
	static final List<String> DEVICES = List.of("Dell Latitude 7440", "ThinkPad T14", "MacBook Pro 14", "HP EliteBook 840",
			"Surface Laptop 5", "Dell UltraSharp monitor");

	static final Map<Category, List<String[]>> TEMPLATES = Map.of(
			Category.NETWORK, List.of(
					new String[] { "VPN disconnects every 30 minutes",
							"Since Monday the VPN client drops about every half hour and has to be reconnected manually. Affects work from {site}. Error in the client log: tunnel keepalive timeout.",
							"Rolled out the updated VPN client profile with a shorter keepalive interval. Verified a 4 hour session without drops." },
					new String[] { "Wi-Fi extremely slow at {site}",
							"Speed tests show under 2 Mbps on the corporate SSID between 10:00 and 15:00. Wired connections are fine. Several colleagues report the same.",
							"Access point firmware was out of date and the channel was overlapping with a neighbour. Updated and moved to a free channel." },
					new String[] { "Cannot reach the shared drive from {site}",
							"Mapped network drive S: shows 'network path not found'. Other internal sites load. Started after the weekend maintenance window.",
							"DNS record for the file server was stale after the migration. Flushed and corrected the record." },
					new String[] { "Intermittent packet loss on the {site} uplink",
							"Video calls freeze for several seconds multiple times per hour. A continuous ping to the gateway shows 8 to 12 percent loss.",
							"Replaced a failing SFP module on the edge switch. Loss is now 0 percent over 24 hours." },
					new String[] { "Printer VLAN unreachable after switch change",
							"Following the switch replacement nobody on floor 3 can print. The printers answer ping from the server room but not from user machines.",
							"Trunk configuration was missing the printer VLAN on the new switch. Added and verified from three workstations." }),
			Category.HARDWARE, List.of(
					new String[] { "Laptop does not charge ({device})",
							"The battery stays at 12 percent with the charger plugged in and the LED stays off. Tried two different power outlets and a second charger.",
							"Faulty DC jack. Swapped the laptop for a loaner and sent the original for repair." },
					new String[] { "Second monitor flickering",
							"The external monitor flickers every few minutes and sometimes goes black for a second. Happens with both HDMI and DisplayPort cables.",
							"Replaced the docking station, which was the source of the signal dropouts." },
					new String[] { "Keyboard keys not responding",
							"The E, R and T keys stopped working on my {device}. External keyboard works. It is hard to work like this.",
							"Keyboard replaced under warranty." },
					new String[] { "Office printer jams on every second page",
							"The shared printer on floor 2 jams on duplex jobs. Cleared the paper path twice, the problem returns immediately.",
							"Pickup roller worn out. Service technician replaced the roller kit." },
					new String[] { "Request for a headset with a working microphone",
							"My headset microphone is inaudible on calls. Colleagues say I sound like I am underwater. I need a replacement for customer calls.",
							"Issued a new USB headset from stock." },
					new String[] { "Laptop fan constantly at full speed",
							"The {device} is very loud and hot even when idle. Battery drains in about 90 minutes.",
							"Dust cleaned and thermal paste renewed. Temperatures back to normal." }),
			Category.SOFTWARE, List.of(
					new String[] { "{app} crashes on startup",
							"After the latest update {app} closes immediately after the splash screen. Reinstalling did not help. Event viewer shows a faulting module.",
							"Cleared the corrupted local profile cache and reinstalled the current build. Confirmed working." },
					new String[] { "{app} very slow since this morning",
							"Pages take 20 to 30 seconds to load in {app}. Colleagues in {site} see the same. Status page shows no incident.",
							"Vendor confirmed a degraded node in their region and failed over. Response times are normal again." },
					new String[] { "Request to install Visual Studio Code",
							"I need VS Code with the Java and Docker extensions for the new data project. Approved by my manager.",
							"Deployed through the software portal with the approved extension pack." },
					new String[] { "Excel macro stopped working after update",
							"The month-end reporting macro fails with a runtime error 1004 since the Office update on Tuesday. Needed for close on Friday.",
							"Updated the macro to use the new object model and re-enabled the trusted location." },
					new String[] { "Outlook search returns no results",
							"Searching my mailbox finds nothing older than last week. Indexing status shows complete but results are empty.",
							"Rebuilt the Windows search index and the Outlook data file. Search works again." },
					new String[] { "License expired message in {app}",
							"A banner says my license expired yesterday and features are read-only. I renewed nothing and nobody told me.",
							"Seat was released by the automatic cleanup. Reassigned the license and refreshed the entitlement." }),
			Category.ACCESS, List.of(
					new String[] { "Locked out of my account after password change",
							"I changed my password yesterday and now my account is locked. The reset page says my verification code is invalid.",
							"Unlocked the account and re-enrolled the authenticator app." },
					new String[] { "Need access to the finance shared folder",
							"I joined the finance team this week and cannot open the Finance/Reports folder. Access approved by my manager, attached to the ticket.",
							"Added the user to the finance reports security group." },
					new String[] { "MFA codes not accepted",
							"The six digit codes from my authenticator are rejected every time. My phone time is set automatically.",
							"Time drift on the token. Resynchronised the token and verified a login." },
					new String[] { "New joiner needs accounts and a laptop",
							"Starting on Monday in {site}. Needs email, {app}, VPN and the standard developer laptop.",
							"All accounts provisioned and the laptop handed over at onboarding." },
					new String[] { "Cannot sign in to {app} (SSO error)",
							"Single sign-on redirects back to the login page in a loop. Works in a private window, fails in my normal browser.",
							"Stale session cookie for the identity provider. Cleared cookies and confirmed login." }),
			Category.SECURITY, List.of(
					new String[] { "Suspicious phishing email received",
							"An email claiming to be from payroll asks to confirm bank details via a link. The sender domain looks like a lookalike. I did not click.",
							"Confirmed phishing. Domain blocked, message purged from all mailboxes, users reminded." },
					new String[] { "Antivirus flagged a file on my laptop",
							"Endpoint protection quarantined a file from my Downloads folder and showed a high severity alert. Want to be sure nothing else is affected.",
							"Full scan came back clean. The file was a known false positive and was allow-listed." },
					new String[] { "Lost company phone",
							"I left my work phone in a taxi last night. It has email and the MFA app installed. Please lock it.",
							"Device remotely locked and wiped, sessions revoked, replacement issued." },
					new String[] { "Unusual login attempts reported on my account",
							"I received several 'new sign-in' notices from locations I have never been to. I changed my password already.",
							"Sessions revoked, credentials reset and sign-in logs reviewed. No data access found." },
					new String[] { "Request: security review for a new vendor tool",
							"We would like to trial a diagramming tool that stores data in the vendor cloud. Need a risk assessment before we onboard it.",
							"Assessment completed, tool approved with SSO and data residency conditions." }),
			Category.OTHER, List.of(
					new String[] { "Conference room display not working",
							"The wireless presentation display in the large conference room at {site} shows no signal. Client meeting at 14:00 tomorrow.",
							"Replaced the HDMI-over-IP receiver and re-paired the display." },
					new String[] { "Desk phone has no dial tone",
							"My desk phone shows 'registering' and never connects. It worked before I moved desks.",
							"Port was not patched to the voice VLAN. Patched and registered." },
					new String[] { "Question about the backup policy",
							"How long are files in the team share kept in backup? We need to know for an audit questionnaire.",
							"Shared the documented retention policy and the restore procedure." },
					new String[] { "Badge reader at {site} entrance fails intermittently",
							"The reader rejects valid badges on the first attempt, then lets them in on the second try.",
							"Reader firmware updated and the antenna realigned." }));

	static final List<String> COMMENTS_PUBLIC_STAFF = List.of(
			"Thanks for reporting this. I am looking into it now.",
			"Could you tell me when this first started and whether it happens on other machines too?",
			"I have reproduced the issue and I am working on a fix.",
			"Applied a change on our side, could you please try again and let me know?",
			"We are waiting for the vendor to confirm. I will update you as soon as I hear back.",
			"A fix is rolling out this afternoon. No action needed from you.");

	static final List<String> COMMENTS_PUBLIC_REQUESTER = List.of(
			"Still happening for me, it got worse this morning.",
			"Thanks, that helped. It works now.",
			"More details: it only happens when I am not on the office network.",
			"Any update on this? It is blocking my work.",
			"Attached a screenshot of the error message.");

	static final List<String> COMMENTS_INTERNAL = List.of(
			"Checked the logs, nothing unusual. Suspect the recent change window.",
			"Same symptoms as the earlier ticket from last week, linking for context.",
			"Escalating to the platform team if this is not solved by end of day.",
			"Vendor ticket opened, reference noted in the knowledge base.",
			"Waiting on the user, will auto-follow up tomorrow morning.");
}
