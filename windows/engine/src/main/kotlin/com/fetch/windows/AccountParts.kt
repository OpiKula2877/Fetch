package com.fetch.windows

import android.content.Context
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import com.fetch.core.call.CallManager
import com.fetch.core.call.FileShare
import com.fetch.core.data.BackupManager
import com.fetch.core.data.ChatRepository
import com.fetch.core.data.DataModule
import com.fetch.core.data.EventRepository
import com.fetch.core.data.IdentityRepository
import com.fetch.core.data.LockRepository
import com.fetch.core.data.Notifier
import com.fetch.core.data.ScheduleRepository
import com.fetch.core.data.ServerRepository
import com.fetch.core.data.StoryRepository
import com.fetch.core.data.UpdateRepository
import com.fetch.core.data.engine.MessagingEngine
import com.fetch.core.database.DatabaseModule
import com.fetch.core.database.FetchDatabase
import com.fetch.core.datastore.SettingsStore
import com.fetch.core.link.LinkGuest
import com.fetch.core.link.LinkHost
import com.fetch.feature.calls.CallViewModel
import com.fetch.feature.calls.CallsViewModel
import com.fetch.feature.contacts.AddContactViewModel
import com.fetch.feature.contacts.ContactDetailViewModel
import com.fetch.feature.contacts.ContactsViewModel
import com.fetch.feature.contacts.GroupInfoViewModel
import com.fetch.feature.contacts.MyCodeViewModel
import com.fetch.feature.contacts.PickContactsViewModel
import com.fetch.feature.conversation.ConversationViewModel
import com.fetch.feature.home.HomeViewModel
import com.fetch.feature.lock.LockViewModel
import com.fetch.feature.onboarding.OnboardingViewModel
import com.fetch.feature.servers.CreateServerViewModel
import com.fetch.feature.servers.ForumViewModel
import com.fetch.feature.servers.JoinServerViewModel
import com.fetch.feature.servers.ServerViewModel
import com.fetch.feature.servers.ServersViewModel
import com.fetch.feature.settings.SettingsViewModel
import com.fetch.feature.stories.StoriesViewModel
import dagger.Binds
import dagger.BindsInstance
import dagger.Component
import dagger.MapKey
import dagger.Module
import dagger.Subcomponent
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.multibindings.IntoMap
import javax.inject.Provider
import javax.inject.Singleton
import kotlin.reflect.KClass

/** Everything one account is made of. Two accounts share nothing but the code. */
@Singleton
@Component(modules = [DataModule::class, DatabaseModule::class])
interface AccountParts {
    val media: com.fetch.core.data.MediaRepository
    val cards: com.fetch.core.data.LinkCards
    val engine: MessagingEngine
    val identity: IdentityRepository
    val lock: LockRepository
    val settings: SettingsStore
    val servers: ServerRepository
    val calls: CallManager
    val files: FileShare
    val later: ScheduleRepository
    val events: EventRepository
    val chats: ChatRepository
    val stories: StoryRepository
    val updates: UpdateRepository
    val backup: BackupManager
    val database: FetchDatabase
    /** For computers that show this account. */
    val host: LinkHost
    /** For an account that lives on a phone. */
    val guest: LinkGuest
    val models: ModelParts.Factory

    @Component.Factory
    interface Factory {
        fun make(@BindsInstance @ApplicationContext context: Context, @BindsInstance notifier: Notifier): AccountParts
    }
}

@MapKey
@Retention(AnnotationRetention.RUNTIME)
annotation class ModelKey(val value: KClass<out ViewModel>)

/** Makes the models behind the screens, each with the arguments its screen was opened with. */
@Subcomponent(modules = [Models::class])
interface ModelParts {
    val all: Map<Class<out ViewModel>, @JvmSuppressWildcards Provider<ViewModel>>

    @Subcomponent.Factory
    interface Factory { fun make(@BindsInstance state: SavedStateHandle): ModelParts }
}

@Module
interface Models {
    @Binds @IntoMap @ModelKey(CallViewModel::class) fun call(m: CallViewModel): ViewModel
    @Binds @IntoMap @ModelKey(CallsViewModel::class) fun calls(m: CallsViewModel): ViewModel
    @Binds @IntoMap @ModelKey(ContactsViewModel::class) fun contacts(m: ContactsViewModel): ViewModel
    @Binds @IntoMap @ModelKey(AddContactViewModel::class) fun addContact(m: AddContactViewModel): ViewModel
    @Binds @IntoMap @ModelKey(MyCodeViewModel::class) fun myCode(m: MyCodeViewModel): ViewModel
    @Binds @IntoMap @ModelKey(ContactDetailViewModel::class) fun contactDetail(m: ContactDetailViewModel): ViewModel
    @Binds @IntoMap @ModelKey(PickContactsViewModel::class) fun pickContacts(m: PickContactsViewModel): ViewModel
    @Binds @IntoMap @ModelKey(GroupInfoViewModel::class) fun groupInfo(m: GroupInfoViewModel): ViewModel
    @Binds @IntoMap @ModelKey(ConversationViewModel::class) fun conversation(m: ConversationViewModel): ViewModel
    @Binds @IntoMap @ModelKey(HomeViewModel::class) fun home(m: HomeViewModel): ViewModel
    @Binds @IntoMap @ModelKey(StoriesViewModel::class) fun stories(m: StoriesViewModel): ViewModel
    @Binds @IntoMap @ModelKey(LockViewModel::class) fun lock(m: LockViewModel): ViewModel
    @Binds @IntoMap @ModelKey(OnboardingViewModel::class) fun onboarding(m: OnboardingViewModel): ViewModel
    @Binds @IntoMap @ModelKey(ServersViewModel::class) fun servers(m: ServersViewModel): ViewModel
    @Binds @IntoMap @ModelKey(CreateServerViewModel::class) fun createServer(m: CreateServerViewModel): ViewModel
    @Binds @IntoMap @ModelKey(JoinServerViewModel::class) fun joinServer(m: JoinServerViewModel): ViewModel
    @Binds @IntoMap @ModelKey(ServerViewModel::class) fun server(m: ServerViewModel): ViewModel
    @Binds @IntoMap @ModelKey(ForumViewModel::class) fun forum(m: ForumViewModel): ViewModel
    @Binds @IntoMap @ModelKey(com.fetch.feature.onboarding.LinkPhoneViewModel::class) fun linkPhone(m: com.fetch.feature.onboarding.LinkPhoneViewModel): ViewModel
    @Binds @IntoMap @ModelKey(com.fetch.feature.settings.ComputersViewModel::class) fun computers(m: com.fetch.feature.settings.ComputersViewModel): ViewModel
    @Binds @IntoMap @ModelKey(SettingsViewModel::class) fun settings(m: SettingsViewModel): ViewModel
}
