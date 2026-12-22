package de.silvertax.merks.parse

import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate
import java.time.LocalDateTime

class RuleParserEnTest {
    // A Wednesday evening, as in the German tests.
    private val now = LocalDateTime.of(2026, 11, 11, 20, 0)

    private fun check(
        text: String, kind: Kind, start: String?, title: String, allDay: Boolean = false, repeat: Repeat? = null,
        end: String? = null, at: LocalDateTime = now,
    ) {
        val p = RuleParserEn.parse(text, at, monthFirst = true)
        assertEquals("kind of '$text'", kind, p.kind)
        assertEquals("start of '$text'", start?.let { LocalDateTime.parse(it) }, p.start)
        assertEquals("end of '$text'", end?.let { LocalDateTime.parse(it) }, p.end)
        assertEquals("title of '$text'", title, p.title)
        assertEquals("allDay of '$text'", allDay, p.allDay)
        assertEquals("repeat of '$text'", repeat, p.repeat)
    }

    private val wednesdayMorning = LocalDateTime.of(2026, 11, 11, 9, 0)
    private val mondayMorning = LocalDateTime.of(2026, 11, 9, 9, 0)
    private val saturdayMorning = LocalDateTime.of(2026, 11, 14, 10, 0)

    @Test fun tomorrowAtTen() = check("Tomorrow at 10 dentist", Kind.APPOINTMENT, "2026-11-12T10:00", "Dentist")

    @Test fun weekdayWithPm() = check(
        "Dentist appointment on Tuesday at 2:30 pm", Kind.APPOINTMENT, "2026-11-17T14:30", "Dentist appointment",
    )

    @Test fun reminderInMinutes() = check(
        "Remind me in 20 minutes to take the laundry out", Kind.REMINDER, "2026-11-11T20:20", "Take the laundry out",
    )

    // A birthday comes back every year, also when that is not said.
    @Test fun monthNameAllDay() = check(
        "Grandma's birthday on December 3rd", Kind.APPOINTMENT, "2026-12-03T00:00", "Grandma's birthday", allDay = true,
        repeat = Repeat(RepeatUnit.YEAR, 1),
    )

    @Test fun dayAfterTomorrow() = check(
        "Day after tomorrow at 2:30 pm hairdresser", Kind.APPOINTMENT, "2026-11-13T14:30", "Hairdresser",
    )

    @Test fun plainNote() = check("Buy milk and bread", Kind.NOTE, null, "Buy milk and bread")

    @Test fun noteWithoutTime() = check("I'll take care of a present", Kind.NOTE, null, "I'll take care of a present")

    @Test fun eveningWord() = check("Friday evening cinema with Peter", Kind.APPOINTMENT, "2026-11-13T19:00", "Cinema with Peter")

    @Test fun clockTime() = check("Monday at 9:15 car repair shop", Kind.APPOINTMENT, "2026-11-16T09:15", "Car repair shop")

    @Test fun pmToday() = check("At 10 pm take pills", Kind.REMINDER, "2026-11-11T22:00", "Take pills")

    @Test fun spokenHourRollsToTomorrow() = check("At 3 call Klaus", Kind.REMINDER, "2026-11-12T15:00", "Call Klaus")

    @Test fun quarterTo() = check(
        "Thursday quarter to eight in the evening choir", Kind.APPOINTMENT, "2026-11-12T19:45", "Choir",
    )

    @Test fun halfPast() = check("Half past two tomorrow doctor", Kind.APPOINTMENT, "2026-11-12T14:30", "Doctor")

    @Test fun nextWeek() = check(
        "Next week car inspection", Kind.APPOINTMENT, "2026-11-18T00:00", "Car inspection", allDay = true,
    )

    @Test fun pastDateRollsToNextYear() = check(
        "March 5th file the taxes", Kind.APPOINTMENT, "2027-03-05T00:00", "File the taxes", allDay = true,
    )

    @Test fun everyMonday() = check(
        "Every Monday take out the trash", Kind.APPOINTMENT, "2026-11-16T00:00", "Take out the trash",
        allDay = true, repeat = Repeat(RepeatUnit.WEEK, 1),
    )

    @Test fun everyDayAt8am() = check(
        "Every day at 8 am take pills", Kind.REMINDER, "2026-11-12T08:00", "Take pills",
        repeat = Repeat(RepeatUnit.DAY, 1),
    )

    @Test fun everyTwoWeeks() = check(
        "Every two weeks on Friday at 3 pm foot care", Kind.APPOINTMENT, "2026-11-13T15:00", "Foot care",
        repeat = Repeat(RepeatUnit.WEEK, 2),
    )

    @Test fun everyOtherWeek() = check(
        "Every other week on Saturday cleaning", Kind.APPOINTMENT, "2026-11-14T00:00", "Cleaning",
        allDay = true, repeat = Repeat(RepeatUnit.WEEK, 2),
    )

    @Test fun everyYear() = check(
        "Every year on December 3rd grandma's birthday", Kind.APPOINTMENT, "2026-12-03T00:00", "Grandma's birthday",
        allDay = true, repeat = Repeat(RepeatUnit.YEAR, 1),
    )

    @Test fun everyEveningReminder() = check(
        "Remind me every evening to take my pills", Kind.REMINDER, "2026-11-12T19:00", "Take my pills",
        repeat = Repeat(RepeatUnit.DAY, 1),
    )

    @Test fun everyMonthOnTheFirst() = check(
        "Pay rent every month on the 1st", Kind.APPOINTMENT, "2026-12-01T00:00", "Pay rent",
        allDay = true, repeat = Repeat(RepeatUnit.MONTH, 1),
    )

    @Test fun tonight() = check("Tonight at 8 party at Anna's", Kind.APPOINTMENT, "2026-11-11T20:00", "Party at Anna's")

    @Test fun inAnHour() = check("Remind me in an hour to call mum", Kind.REMINDER, "2026-11-11T21:00", "Call mum")

    // Ranges

    @Test fun rangeFromTo() = check(
        "Tomorrow from 10 to 12 handyman", Kind.APPOINTMENT, "2026-11-12T10:00", "Handyman", end = "2026-11-12T12:00",
    )

    @Test fun rangeAmPm() = check(
        "Handyman tomorrow from 10 a.m. to 12 p.m.", Kind.APPOINTMENT, "2026-11-12T10:00", "Handyman", end = "2026-11-12T12:00",
    )

    @Test fun rangePmOnlyAtTheEnd() = check(
        "Friday from 2 to 4 pm card club", Kind.APPOINTMENT, "2026-11-13T14:00", "Card club", end = "2026-11-13T16:00",
    )

    @Test fun rangeBetween() = check(
        "Meeting tomorrow between 2 and 4", Kind.APPOINTMENT, "2026-11-12T14:00", "Meeting", end = "2026-11-12T16:00",
    )

    @Test fun rangeAcrossNoon() = check(
        "Between 11 and 1 lunch with Tom", Kind.APPOINTMENT, "2026-11-12T11:00", "Lunch with Tom", end = "2026-11-12T13:00",
    )

    @Test fun rangeWithMinutesStaysInTheMorning() = check(
        "9:30 to 11 physio", Kind.APPOINTMENT, "2026-11-12T09:30", "Physio", end = "2026-11-12T11:00",
    )

    @Test fun tenToTwelveIsNoRange() {
        // "ten to twelve" can be 11:50, so without "from" or am/pm no range is made of it.
        assertEquals(null, RuleParserEn.parse("ten to twelve", now).end)
    }

    @Test fun severalDaysWeekdays() = check(
        "Monday to Friday vacation", Kind.APPOINTMENT, "2026-11-16T00:00", "Vacation", allDay = true, end = "2026-11-20T00:00",
    )

    @Test fun severalDaysMonth() = check(
        "From December 20 to 23 vacation", Kind.APPOINTMENT, "2026-12-20T00:00", "Vacation", allDay = true,
        end = "2026-12-23T00:00",
    )

    @Test fun severalDaysOverNewYear() = check(
        "Dec 28 - Jan 3 skiing", Kind.APPOINTMENT, "2026-12-28T00:00", "Skiing", allDay = true, end = "2027-01-03T00:00",
    )

    // Hours without am/pm

    @Test fun todayAtNineInTheEvening() = check("Today at 9 take pills", Kind.REMINDER, "2026-11-11T21:00", "Take pills")

    @Test fun bareHourTakesTheComingEvening() = check("At 9 call Peter", Kind.REMINDER, "2026-11-11T21:00", "Call Peter")

    @Test fun bareTenStaysTomorrowMorning() = check("At 10 dentist", Kind.APPOINTMENT, "2026-11-12T10:00", "Dentist")

    @Test fun bareHourStillAheadToday() = check(
        "At 10 dentist", Kind.APPOINTMENT, "2026-11-11T10:00", "Dentist", at = wednesdayMorning,
    )

    @Test fun clockTimeIsAfternoon() = check("Pick up the kids at 3:15", Kind.APPOINTMENT, "2026-11-12T15:15", "Pick up the kids")

    @Test fun midnight() = check("At midnight take the medicine", Kind.REMINDER, "2026-11-11T23:59", "Take the medicine")

    @Test fun thisAfternoon() = check(
        "This afternoon call the plumber", Kind.REMINDER, "2026-11-11T15:00", "Call the plumber", at = wednesdayMorning,
    )

    // Soon: reminders

    @Test fun inTwoHoursIsAReminder() = check("In 2 hours take pills", Kind.REMINDER, "2026-11-11T22:00", "Take pills")

    @Test fun inHalfAnHourIsAReminder() = check(
        "In half an hour turn off the oven", Kind.REMINDER, "2026-11-11T20:30", "Turn off the oven",
    )

    // Series

    @Test fun everyOtherWednesday() = check(
        "Every other Wednesday choir at 6 pm", Kind.APPOINTMENT, "2026-11-18T18:00", "Choir",
        repeat = Repeat(RepeatUnit.WEEK, 2),
    )

    @Test fun everySecondWednesday() = check(
        "Every second Wednesday choir at 6 pm", Kind.APPOINTMENT, "2026-11-18T18:00", "Choir",
        repeat = Repeat(RepeatUnit.WEEK, 2),
    )

    @Test fun everyWeekday() = check(
        "Every weekday at 7 am walk the dog", Kind.REMINDER, "2026-11-12T07:00", "Walk the dog",
        repeat = Repeat(RepeatUnit.WORKDAY, 1),
    )

    @Test fun weekdaySeriesStartsOnMonday() = check(
        "On weekdays at 7 am walk the dog", Kind.REMINDER, "2026-11-16T07:00", "Walk the dog",
        repeat = Repeat(RepeatUnit.WORKDAY, 1), at = saturdayMorning,
    )

    @Test fun dayOfEveryMonth() = check(
        "On the 15th of every month pay rent", Kind.APPOINTMENT, "2026-11-15T00:00", "Pay rent",
        allDay = true, repeat = Repeat(RepeatUnit.MONTH, 1),
    )

    // Dates

    @Test fun weekdayAndDay() = check("Friday the 20th cinema", Kind.APPOINTMENT, "2026-11-20T00:00", "Cinema", allDay = true)

    @Test fun aWeekFromFriday() = check("A week from Friday cinema", Kind.APPOINTMENT, "2026-11-20T00:00", "Cinema", allDay = true)

    @Test fun dayOfMonthAlone() = check("On the 15th dentist", Kind.APPOINTMENT, "2026-11-15T00:00", "Dentist", allDay = true)

    @Test fun firstOfNextMonth() = check(
        "On the 1st of next month rent", Kind.APPOINTMENT, "2026-12-01T00:00", "Rent", allDay = true,
    )

    @Test fun ordinalBeforeANounIsNoDate() = check("Take the 2nd dose", Kind.NOTE, null, "Take the 2nd dose")

    @Test fun birthdayNumberStaysInTitle() = check(
        "Anna's 30th birthday on Saturday at 7", Kind.APPOINTMENT, "2026-11-14T19:00", "Anna's 30th birthday",
    )

    @Test fun weekdayNextWeek() = check(
        "Wednesday next week foot care at 11", Kind.APPOINTMENT, "2026-11-18T11:00", "Foot care", at = mondayMorning,
    )

    @Test fun nextWeekWeekday() = check(
        "Next week Wednesday foot care at 11", Kind.APPOINTMENT, "2026-11-18T11:00", "Foot care", at = mondayMorning,
    )

    @Test fun weekend() = check("This weekend wash the car", Kind.APPOINTMENT, "2026-11-14T00:00", "Wash the car", allDay = true)

    @Test fun firstMondayOfTheMonth() = check(
        "The first Monday of the month seniors club", Kind.APPOINTMENT, "2026-12-07T00:00", "Seniors club", allDay = true,
    )

    @Test fun weekdayWithDateLeavesTitle() = check(
        "Friday, November 20th at 2 pm haircut", Kind.APPOINTMENT, "2026-11-20T14:00", "Haircut",
    )

    @Test fun slashDateFollowsTheRegion() {
        assertEquals(LocalDateTime.parse("2026-12-03T00:00"), RuleParserEn.parse("On 12/3 doctor", now, monthFirst = true).start)
        assertEquals(LocalDateTime.parse("2027-03-12T00:00"), RuleParserEn.parse("On 12/3 doctor", now, monthFirst = false).start)
        // A day above 12 is clear either way.
        assertEquals(LocalDateTime.parse("2026-12-25T00:00"), RuleParserEn.parse("12/25 Christmas party", now, monthFirst = false).start)
    }

    @Test fun plainNumbersStayNotes() {
        check("Buy 2 apples", Kind.NOTE, null, "Buy 2 apples")
        check("The 3 kids need new shoes", Kind.NOTE, null, "The 3 kids need new shoes")
    }

    // ---- Days that come back every year ----

    private fun repeatOf(text: String) = RuleParserEn.parse(text, now, monthFirst = true).repeat
    private val yearly = Repeat(RepeatUnit.YEAR, 1)

    @Test fun birthdaysRepeatYearlyWithoutSayingSo() {
        assertEquals(yearly, repeatOf("Mom's birthday on March 3"))
        assertEquals(yearly, repeatOf("Our wedding anniversary on June 12"))
        assertEquals(yearly, repeatOf("Birthday of Uncle Tom on May 5th"))
        assertEquals(yearly, repeatOf("Remind me on March 3 about Mom's birthday"))
    }

    @Test fun whatIsForTheDayStaysSingle() {
        assertEquals(null, repeatOf("Buy a present for Tom's birthday on Friday"))
        assertEquals(null, repeatOf("Birthday party at Anna's on Saturday"))
        assertEquals(null, repeatOf("Mom's birthday dinner on Saturday"))
        assertEquals(null, repeatOf("Mom's birthday on Saturday at 3 pm"))
    }

    // Dates in words, as typed or written by some speech recognition.

    @Test fun dayOfMonthInWords() {
        check("Ronny's birthday on February first", Kind.APPOINTMENT, "2027-02-01T00:00", "Ronny's birthday", allDay = true, repeat = yearly)
        check("Ronny birthday the first of February", Kind.APPOINTMENT, "2027-02-01T00:00", "Ronny birthday", allDay = true, repeat = yearly)
        check("Lea's birthday on the twenty-first of March", Kind.APPOINTMENT, "2027-03-21T00:00", "Lea's birthday", allDay = true, repeat = yearly)
        // Not next to a month: words like any other.
        check("First things first", Kind.NOTE, null, "First things first")
    }

    @Test fun birthdayTitlesWithoutLeftovers() {
        check("It's Tom's birthday on May 5", Kind.APPOINTMENT, "2027-05-05T00:00", "Tom's birthday", allDay = true, repeat = yearly)
        check("Ronny's birthday is on the 14th of February", Kind.APPOINTMENT, "2027-02-14T00:00", "Ronny's birthday", allDay = true, repeat = yearly)
    }

    // ---------- 0.27: more ways to say a day and a time ----------

    private val tuesdayAfternoon = LocalDateTime.of(2026, 12, 22, 14, 5)
    private fun says(text: String, start: String?, title: String, kind: Kind = Kind.APPOINTMENT, allDay: Boolean = false, end: String? = null, repeat: Repeat? = null) =
        check(text, kind, start, title, allDay = allDay, end = end, repeat = repeat, at = tuesdayAfternoon)

    @Test fun hoursAsPeopleSayThem() {
        says("Tomorrow at half eight breakfast", "2026-12-23T08:30", "Breakfast")
        says("Tomorrow at ten past eight bus", "2026-12-23T08:10", "Bus")
        says("Tomorrow at five to nine school", "2026-12-23T08:55", "School")
        says("Friday shortly after ten coffee with Gina", "2026-12-25T10:00", "Coffee with Gina")
        says("Tomorrow at eight thirty school", "2026-12-23T08:30", "School")
        says("From 10 pm to 1 am night shift", "2026-12-22T22:00", "Night shift", end = "2026-12-23T01:00")
        // What it is about says which half of the day; a number of pages is no time.
        says("Breakfast at 7", "2026-12-23T07:00", "Breakfast")
        says("Friday at 8 movies", "2026-12-25T20:00", "Movies")
        says("Read chapter 10 to 12", null, "Read chapter 10 to 12", Kind.NOTE)
    }

    @Test fun daysFurtherAhead() {
        says("Monday in a week at 10 doctor", "2027-01-04T10:00", "Doctor")
        says("In three weeks on Wednesday at 8 blood work", "2027-01-13T08:00", "Blood work")
        says("The week after next Tuesday urologist 8:15 am", "2027-01-05T08:15", "Urologist")
        says("In half a year dentist checkup", "2027-06-22T00:00", "Dentist checkup", allDay = true)
        says("End of January do taxes", "2027-01-31T00:00", "Do taxes", allDay = true)
        says("End of next week return the package", "2027-01-01T00:00", "Return the package", allDay = true)
        says("February 29 celebrate leap day", "2028-02-29T00:00", "Celebrate leap day", allDay = true)
    }

    @Test fun daysByTheirName() {
        says("Christmas Eve at 5 pm church", "2026-12-24T17:00", "Christmas Eve church")
        says("Easter Monday egg hunt", "2027-03-29T00:00", "Easter Monday egg hunt", allDay = true)
        says("Good Friday closed", "2027-03-26T00:00", "Good Friday closed", allDay = true)
        says("New Year's Eve party at 8 pm", "2026-12-31T20:00", "New Year's Eve party")
        says("Gift for Christmas for mom", null, "Gift for Christmas for mom", Kind.NOTE)
    }

    @Test fun lengthsAndSeveralDays() {
        says("Tomorrow at 10 massage for two hours", "2026-12-23T10:00", "Massage", end = "2026-12-23T12:00")
        says("Tomorrow 10 to 12 plumber", "2026-12-23T10:00", "Plumber", end = "2026-12-23T12:00")
        says("Starting January 3 for two weeks vacation", "2027-01-03T00:00", "Vacation", allDay = true, end = "2027-01-16T00:00")
        says("Monday to Friday at 8 am training", "2026-12-28T08:00", "Training", repeat = Repeat(RepeatUnit.DAY, 1, LocalDate.parse("2027-01-01")))
    }

    @Test fun moreRhythms() {
        says("Every first Monday of the month meetup 7 pm", "2027-01-04T19:00", "Meetup", repeat = Repeat(RepeatUnit.NTH_WEEKDAY, 1))
        says("Every last Friday of the month beers at 6 pm", "2026-12-25T18:00", "Beers", repeat = Repeat(RepeatUnit.LAST_WEEKDAY, 1))
        says("Once a year car inspection on June 5", "2027-06-05T00:00", "Car inspection", allDay = true, repeat = Repeat(RepeatUnit.YEAR, 1))
        val march = Repeat(RepeatUnit.WEEK, 1, LocalDate.parse("2027-03-31"))
        says("Every Wednesday 4 pm swimming until the end of March", "2026-12-23T16:00", "Swimming", repeat = march)
        says("Every Wednesday 4 pm swimming until March 31", "2026-12-23T16:00", "Swimming", repeat = march)
    }

    @Test fun whenToRemindOfAnAppointment() {
        fun reminds(text: String, title: String, vararg times: Int) {
            val p = RuleParserEn.parse(text, tuesdayAfternoon)
            assertEquals(text, Kind.APPOINTMENT, p.kind)
            assertEquals(text, title, p.title)
            assertEquals(text, times.toList(), p.remind)
        }
        reminds("Tomorrow at 10 dentist, remind me two hours before", "Dentist", 120)
        reminds("Dentist tomorrow 10 am with a reminder 30 minutes before", "Dentist", 30)
        reminds("Dentist tomorrow at 10 remind me the evening before", "Dentist", Ahead.EVE)
        reminds("Friday 2 pm flight, remind me a day and three hours before", "Flight", Ahead.DAY, 180)
        reminds("Tomorrow at 10 dentist without reminder", "Dentist")
    }

    @Test fun thingsToDoRingOnTime() {
        says("Wake me up tomorrow at 6", "2026-12-23T06:00", "Get up", Kind.REMINDER)
        says("Set an alarm for 7 am", "2026-12-23T07:00", "Get up", Kind.REMINDER)
        says("Take pills at 8", "2026-12-22T20:00", "Take pills", Kind.REMINDER)
        says("Injection at Dr. Miller tomorrow at 8", "2026-12-23T08:00", "Injection at Dr. Miller")
        says("Remind me in 20 minutes about the laundry", "2026-12-22T14:25", "Laundry", Kind.REMINDER)
    }
}
