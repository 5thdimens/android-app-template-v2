package com.template.feature.fieldsync

import androidx.navigation3.runtime.NavKey
import kotlinx.serialization.Serializable

/**
 * FieldSync Navigation3 route contracts. `:app` registers the entries;
 * this feature never imports `:app`. Tab roots ([SurveysRoute],
 * [GuidelinesRoute]) are replaced on tab switch; detail/form routes are
 * pushed above the active tab.
 */
@Serializable
data object SignInRoute : NavKey

@Serializable
data object SurveysRoute : NavKey

@Serializable
data object GuidelinesRoute : NavKey

/** Blank [surveyId] = create new; set = edit existing. */
@Serializable
data class NewSurveyRoute(val surveyId: String = "") : NavKey

@Serializable
data class SubmissionDetailRoute(val surveyId: String) : NavKey
