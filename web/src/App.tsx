import { BrowserRouter, Navigate, Route, Routes } from 'react-router'
import UnitProvider from './features/units/UnitProvider'
import QueryScope from './api/QueryScope'
import ResetTokenScope from './features/auth/ResetTokenScope'
import { identityOf } from './features/auth/api'
import { useSession } from './features/auth/hooks/useSession'
import { useSyncLoop } from './features/sync/useSyncLoop'
import { usePersistentStorage } from './lib/storagePersistence'
import ConflictBanner from './components/ConflictBanner'
import ErrorBoundary from './components/ErrorBoundary'
import DeadLetterNotice from './components/DeadLetterNotice'
import OfflineIndicator from './components/OfflineIndicator'
import PendingDeletionBanner from './features/account/PendingDeletionBanner'
import NavBar from './components/NavBar'
import LoginPage from './routes/auth/LoginPage'
import RegisterPage from './routes/auth/RegisterPage'
import ForgotPasswordPage from './routes/auth/ForgotPasswordPage'
import ResetPasswordPage from './routes/auth/ResetPasswordPage'
import RoutinesPage from './routes/RoutinesPage'
import RoutineEditorPage from './routes/RoutineEditorPage'
import SessionsPage from './routes/SessionsPage'
import SessionPage from './routes/SessionPage'
import WelcomePage from './routes/WelcomePage'
import ExercisesPage from './routes/ExercisesPage'
import ExerciseEditorPage from './routes/ExerciseEditorPage'
import ExerciseDetailPage from './routes/ExerciseDetailPage'
import StatsPage from './routes/StatsPage'
import StatsExercisePage from './routes/StatsExercisePage'
import MeasurementsPage from './routes/MeasurementsPage'
import BalancePage from './features/balance/BalancePage'
import RecoveryPage from './features/recovery/RecoveryPage'
import SymptomDiaryPage from './routes/SymptomDiaryPage'
import SymptomEditorPage from './routes/SymptomEditorPage'
import SettingsPage from './routes/SettingsPage'
import SettingsExportPage from './routes/SettingsExportPage'
import SettingsDataPage from './routes/SettingsDataPage'
import SettingsTokensPage from './routes/SettingsTokensPage'
import SettingsPasswordPage from './routes/SettingsPasswordPage'
import SettingsInvitesPage from './routes/SettingsInvitesPage'
import SettingsInstallPage from './routes/SettingsInstallPage'
import SettingsRemindersPage from './routes/SettingsRemindersPage'
import AssistantsPage from './features/assistants/AssistantsPage'
import PlacesPage from './routes/PlacesPage'
import RackEditorPage from './routes/RackEditorPage'
import ConsentPage from './features/assistants/ConsentPage'
import { LoginReturn, SignedOutConsent, SignedOutShare } from './features/assistants/ConsentRedirects'
import SharePage from './features/share/SharePage'
import Skeleton from './components/ui/Skeleton'

export function AuthenticatedRoutes() {
  return (
    <Routes>
      <Route path="/welcome" element={<WelcomePage />} />
      <Route path="/routines" element={<RoutinesPage />} />
      <Route path="/routines/:id" element={<RoutineEditorPage />} />
      <Route path="/sessions" element={<SessionsPage />} />
      {/*
        react-router 8 ranks a static segment above a dynamic one regardless of declaration
        order, so `/sessions/new` resolves here rather than to `/sessions/:id` with "new"
        read as an id even if the two routes were swapped. Declared in this order anyway
        because it reads as the more specific route coming first.
      */}
      <Route path="/sessions/new" element={<Navigate to="/routines" replace />} />
      <Route path="/sessions/:id" element={<SessionPage />} />
      <Route path="/exercises" element={<ExercisesPage />} />
      {/*
        `/exercises/new` before `/exercises/:id` for the same reason `/sessions/new` sits
        above `/sessions/:id`: react-router 8 ranks the static segment first regardless, so
        `new` is never read as an id — declared first because the more specific route reads
        better first.
      */}
      <Route path="/exercises/new" element={<ExerciseEditorPage />} />
      <Route path="/exercises/:id" element={<ExerciseDetailPage />} />
      <Route path="/exercises/:id/edit" element={<ExerciseEditorPage />} />
      <Route path="/stats" element={<StatsPage />} />
      {/*
        react-router 8 ranks this static segment above the dynamic sibling, so declaration order
        is for readability rather than behaviour. Exercise ids are UUIDs and therefore cannot
        equal the literal `measurements`. `App.measurements.test.tsx` pins the first fact: the
        static route renders and the dynamic one does not read `measurements` as an id.
      */}
      <Route path="/stats/measurements" element={<MeasurementsPage />} />
      <Route path="/stats/symptoms" element={<SymptomDiaryPage />} />
      <Route path="/stats/symptoms/new" element={<SymptomEditorPage />} />
      <Route path="/stats/symptoms/:id" element={<SymptomEditorPage />} />
      <Route path="/stats/balance" element={<BalancePage />} />
      <Route path="/stats/recovery" element={<RecoveryPage />} />
      <Route path="/stats/:exerciseId" element={<StatsExercisePage />} />
      {/* Identity and sync status; Task 12 adds sign-out here. Before the catch-all. */}
      <Route path="/settings" element={<SettingsPage />} />
      <Route path="/settings/export" element={<SettingsExportPage />} />
      <Route path="/settings/data" element={<SettingsDataPage />} />
      <Route path="/settings/tokens" element={<SettingsTokensPage />} />
      <Route path="/settings/password" element={<SettingsPasswordPage />} />
      <Route path="/settings/invites" element={<SettingsInvitesPage />} />
      <Route path="/settings/reminders" element={<SettingsRemindersPage />} />
      <Route path="/settings/assistants" element={<AssistantsPage />} />
      <Route path="/settings/install" element={<SettingsInstallPage />} />
      <Route path="/settings/places" element={<PlacesPage />} />
      {/*
        R25 (task-13-addendum.md): NOT the brief's `/places/:placeId/equipment` — that path
        is not under `/settings`, so it matches no route above and falls through to the
        catch-all `*` -> /routines redirect below, silently. `WeightEntry.tsx`'s "Describe
        this rack instead" link already points at this corrected path.
      */}
      <Route path="/settings/places/:placeId/equipment" element={<RackEditorPage />} />
      {/*
        Still `/routines`. Sub-project 5b adds the session screens; where the app opens is a
        separate product decision, and neither the design spec nor this sub-project's plan
        asked for it to move. Changing it here also broke the pre-existing offline-routine
        journey, which signs in and expects the routines heading — a silent behaviour change
        caught only once CI ran the e2e suite.
      */}
      <Route path="/oauth/consent" element={<ConsentPage />} />
      <Route path="/share/:token" element={<SharePage />} />
      {/* After sign-in the login page's own route renders here; this sends the user on. */}
      <Route path="/login" element={<LoginReturn />} />
      <Route path="/register" element={<LoginReturn />} />
      <Route path="/reset-password" element={<ResetPasswordPage />} />
      <Route path="*" element={<Navigate to="/routines" replace />} />
    </Routes>
  )
}

export default function App() {
  const { user, loading } = useSession()
  useSyncLoop(user !== null)
  usePersistentStorage(user !== null)

  // The first thing every cold launch shows. SettingsPage already migrated its own copy of this
  // canonical `<p className="p-4">Loading…</p>` to the Skeleton primitive; this was the one call
  // site Task 13 left behind.
  if (loading) return <Skeleton />

  return (
    // Screens remount against a fresh per-user cache (S5); the router and scrubbed reset token survive.
    <BrowserRouter>
      <ResetTokenScope>
        <QueryScope userId={identityOf(user ?? undefined)}>
          <OfflineIndicator />
          {user && <PendingDeletionBanner />}
          {/*
            Beside the conflict banner, not inside it: a conflict is a question for the user, a dead
            letter is a change that will never be sent. The indicator counts only the outbox, so
            without this the permanent refusals are invisible and the app reports everything synced.
          */}
          <DeadLetterNotice />
          <ConflictBanner />
          {/*
            Around the routes and the tab bar, and below the banners: a page that throws while
            rendering is replaced by a way out, while the offline, dead-letter and conflict notices
            stay on screen above it. The tab bar goes with the page, since the route that failed may
            be the one a tab would open.
          */}
          <ErrorBoundary>
            {/*
              Bottom padding so the fixed NavBar never covers the last row of a scrolled list. Derived
              from `--reprise-navbar-height` (index.css) — the bar's own touch-floor height plus its
              border — plus the same safe-area inset the bar pads itself by, rather than a hardcoded
              px value: a fixed number here previously fell out of step when the bar's height changed
              and was never checked against it.
            */}
            <div className="pb-[calc(var(--reprise-navbar-height)+env(safe-area-inset-bottom))]">
              {user ? (
                <UnitProvider><AuthenticatedRoutes /></UnitProvider>
              ) : (
                <Routes>
                  <Route path="/login" element={<LoginPage />} />
                  <Route path="/register" element={<RegisterPage />} />
                  <Route path="/forgot-password" element={<ForgotPasswordPage />} />
                  <Route path="/reset-password" element={<ResetPasswordPage />} />
                  <Route path="/oauth/consent" element={<SignedOutConsent />} />
                  <Route path="/share/:token" element={<SignedOutShare />} />
                  <Route path="*" element={<Navigate to="/login" replace />} />
                </Routes>
              )}
            </div>
            {/*
              After </Routes>, not inside the authenticated fragment: react-router 8 permits only <Route>
              and <React.Fragment> as children of <Routes> and throws at runtime otherwise. Still inside
              <BrowserRouter> because NavBar calls useLocation. The `user &&` guard keeps the bar off the
              login and register screens; it is fixed-position, so trailing document order matches its
              visual position at the bottom edge.
            */}
            {user && <NavBar />}
          </ErrorBoundary>
        </QueryScope>
      </ResetTokenScope>
    </BrowserRouter>
  )
}
