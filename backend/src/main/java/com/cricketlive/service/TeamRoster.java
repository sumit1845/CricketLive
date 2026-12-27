package com.cricketlive.service;

import java.util.List;
import java.util.Map;

public final class TeamRoster {

    private TeamRoster() {}

    private static final Map<String, List<String>> BATTERS = Map.of(
        "Mumbai Mavericks", List.of(
            "Rohan Verma", "Arjun Mehta", "Devansh Rao", "Kabir Sharma",
            "Surya Nair", "Vikram Joshi", "Aarav Kulkarni", "Karan Patel",
            "Nikhil Deshmukh", "Pranav Iyer", "Siddharth Menon"
        ),
        "Chennai Royals", List.of(
            "Karthik Subramanian", "Aditya Krishnan", "Raghav Menon", "Suresh Balaji",
            "Deepak Chari", "Varun Natarajan", "Harishankar Iyer", "Manoj Sundar",
            "Prashanth Pillai", "Ashwin Rajan", "Srinivas Rao"
        ),
        "Bengaluru Strikers", List.of(
            "Vihaan Shetty", "Rishabh Gowda", "Tushar Bhat", "Anirudh Nair",
            "Mayank Hegde", "Nitin Kumar", "Dhruv Acharya", "Chetan Kamath",
            "Rajat Pai", "Girish Rao", "Sandeep Alva"
        ),
        "Delhi Falcons", List.of(
            "Yashwant Malik", "Kunal Khanna", "Arnav Sethi", "Harshvardhan Kapoor",
            "Mohit Tiwari", "Ritesh Bansal", "Gaurav Arora", "Piyush Saxena",
            "Vivek Malhotra", "Shubham Jain", "Tarun Verma"
        )
    );

    private static final Map<String, List<String>> BOWLERS = Map.of(
        "Mumbai Mavericks", List.of("Aarav Kulkarni", "Karan Patel", "Nikhil Deshmukh", "Pranav Iyer", "Siddharth Menon"),
        "Chennai Royals", List.of("Harishankar Iyer", "Ashwin Rajan", "Srinivas Rao", "Prashanth Pillai", "Manoj Sundar"),
        "Bengaluru Strikers", List.of("Chetan Kamath", "Rajat Pai", "Girish Rao", "Sandeep Alva", "Dhruv Acharya"),
        "Delhi Falcons", List.of("Gaurav Arora", "Piyush Saxena", "Vivek Malhotra", "Shubham Jain", "Tarun Verma")
    );

    public static List<String> getBattingOrder(String teamName) {
        return BATTERS.getOrDefault(teamName, List.of(
            teamName + " Batter 1", teamName + " Batter 2", teamName + " Batter 3", teamName + " Batter 4",
            teamName + " Batter 5", teamName + " Batter 6", teamName + " Batter 7", teamName + " Batter 8",
            teamName + " Batter 9", teamName + " Batter 10", teamName + " Batter 11"
        ));
    }

    public static List<String> getBowlers(String teamName) {
        return BOWLERS.getOrDefault(teamName, List.of(
            teamName + " Bowler 1", teamName + " Bowler 2", teamName + " Bowler 3", teamName + " Bowler 4"
        ));
    }
}
